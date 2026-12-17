# Seeder design

The seeder materialises a Neo4j database from a captured `schema.json`. It turns the schema and a scale factor into a
`SeedPlan` and executes that plan against a target database. This document covers the seeding design. The collector
rules for distinct-value counts are in [architecture.md](architecture.md#distinct-value-counts).

---

## Why `__seedId`?

Relationship creation needs random endpoint nodes. For example, each end of a `WORKS_AT` relationship picks a random
`Person` or `Company`. The obvious Cypher approaches do not scale:

```cypher
-- Full cartesian product before LIMIT: O(|Person| × |Company|) work
MATCH (a:Person), (b:Company) WITH a, b ORDER BY rand() LIMIT 50 CREATE ...

-- Full label scan per relationship
MATCH (a:Person) WITH a ORDER BY rand() LIMIT 1 ...
```

At production scale both approaches are too slow. The seeder creates a synthetic dense integer property, `__seedId`,
on every node:

```
Person node 0  → __seedId = 0
Person node 1  → __seedId = 1
...
Person node 99 → __seedId = 99
```

Every node also gets a synthetic `__Seed` label with a uniqueness constraint on `__seedId`. This index covers every
node regardless of its business labels. Endpoint lookup is an O(1) index seek:

```cypher
MATCH (n:__Seed {__seedId: 42})   -- single index seek, any label
```

The seeder samples random integers in Java and sends one `UNWIND` statement per batch. Each batch creates thousands of
relationships in one round trip with O(1) cost per endpoint lookup.

The seeder removes `__Seed` and `__seedId` at the end of the run. The finished database contains neither.

---

## Seed ID space and label ranges

Each label does not get its own `0..N-1` sequence. The planner allocates contiguous slices from one global space. This
handles **HIERARCHY** correctly.

Take `Employee` as a subtype of `Person`. With 1000 persons and 300 employees:

```
__seedId   0 ────── 699     700 ───── 999
labels     :Person           :Person :Employee
```

The 300 `Person+Employee` nodes get both labels and `__seedId` values in `[700, 1000)`. Every node also carries
`__Seed`, so every lookup uses the same index:

| Sample range           | Query                              | Node found                                                 |
|------------------------|------------------------------------|------------------------------------------------------------|
| `[0, 1000)` Person     | `MATCH (n:__Seed {__seedId: 42})`  | Plain Person node                                          |
| `[0, 1000)` Person     | `MATCH (n:__Seed {__seedId: 750})` | Person+Employee node, because an employee is a person      |
| `[700, 1000)` Employee | `MATCH (n:__Seed {__seedId: 750})` | The same Person+Employee node                              |
| `[700, 1000)` Employee | `MATCH (n:__Seed {__seedId: 42})`  | A plain Person node is outside `[700, 1000)` and never sampled |

Sampling a random `Employee` picks an integer in `[700, 1000)`. Sampling a random `Person` picks from `[0, 1000)`,
which includes employees.

`SeedPlan.labelRanges()` stores these intervals as `List<NodeIdRange>`. Each `NodeIdRange` is a named half-open
interval with an inclusive start and an exclusive end. Multiple intervals arise when a label slice is split across
several `NodeCreate` buckets.

`NodeIdRange` exposes `size()` and `contains(id)`. `[10, 15)` has size 5, contains 10 and 14, and excludes 9 and 15.
A zero-length range such as `[10, 10)` is valid and contains nothing. The constructor rejects negative or reversed
bounds. Range order and zero-length ranges are preserved because the planner and both writers rely on them.

**TAG labels** use the same ID space. A `VIP` tag on the first 100 persons occupies `[0, 100)` in the Person space.
After `SET n:VIP` those nodes carry both `:Person` and `:VIP`. Their `__Seed` index entry does not change. Sampling a
random `VIP` node picks `__seedId` from `[0, 100)` and looks it up through `__Seed`.

Tag application changes labels only. `SeedPlan.TagApply` records the tag count per host and its seed-ID slice. Bolt
seeding applies the label to those host nodes. Bulk export writes the same intervals into each row's `:LABEL` column.
The seedability check rejects a TAG that owns properties instead of dropping those properties.

The planner checks uniqueness obligations before any Bolt write or Parquet export. Every member of a node uniqueness or
NODE KEY constraint must be owned by the constrained label under root-first property resolution. The planner rejects
constraints on inherited properties, including child re-declarations, and constraints on TAG-host properties. Some
valid source schemas need reclassification before seeding. The planner infers no conditional host or tag counts.

---

## Relationship seeding: mix-and-batch matrix

Parallel relationship creation causes **write-lock deadlocks** when transactions lock the same node in opposite orders.
The seeder uses a mix-and-batch matrix to avoid deadlocks by construction:

1. Split the start-node seed ID space into N equal buckets.
2. Split the end-node seed ID space into N equal buckets.
3. Build an N×N matrix. Cell (i, j) creates relationships from start bucket i to end bucket j.
4. Assign each cell to diagonal stripe `(j - i + N) % N`.
5. Cells in one stripe share no start or end bucket. Parallel tasks in a stripe cannot contend for the same endpoint
   locks.
6. Run stripes in sequence. Run all cells in each stripe in parallel.

Each cell runs on its own Java virtual thread with its own `Session`. Inside a cell, UNWIND batches run as sequential
auto-commit transactions. The seeder does not use `IN CONCURRENT TRANSACTIONS` for these batches. A single auto-commit
transaction cannot deadlock with itself. Cells in one stripe cannot deadlock with each other because their node sets are
disjoint.

Each UNWIND statement includes `WITH a, b, row ORDER BY id(a), id(b)` before the `CREATE`. Neo4j stores node and
relationship data in the same block. Ordering by `id()` on both endpoints gives sequential block access during writes.
This reduces page faults for dense relationship types when the relationship store is larger than the page cache.

```
N = 4, stripes for a regular (non-self-loop) rel type:

     end:  0   1   2   3
start: 0 [ S0  S1  S2  S3 ]
       1 [ S3  S0  S1  S2 ]
       2 [ S2  S3  S0  S1 ]
       3 [ S1  S2  S3  S0 ]

S0 cells run in parallel, then S1, then S2, then S3.
```

**Self-loops** need different handling. Mirror cells (i, j) and (j, i) share a stripe and try to lock buckets i and j
in opposite orders. The seeder folds the matrix to the upper triangle and keeps cells where i ≤ j only. The same
stripe assignment remains conflict-free.

The seeder distributes each cell's target count round-robin across all live cells. No cell gets more than one extra
relationship relative to another. Effective N is capped at `min(MATRIX_N, startPoolSize, endPoolSize)` to avoid empty
partitions for small labels.

---

## Execution pipeline

| Phase               | Action                                                                               |
|---------------------|--------------------------------------------------------------------------------------|
| Drop or empty check | Clear the target database or fail if it is not empty                                 |
| `__Seed` constraint | Create the uniqueness constraint on `__Seed.__seedId` and wait for the index build    |
| Constraints         | Replay schema constraints before node writes so violations surface early             |
| Nodes               | Batch-create nodes per `NodeCreate` bucket. Each node gets `__Seed` and `__seedId`    |
| Tags                | Apply tag labels through range MATCH on the `__Seed` index                            |
| Relationships       | Matrix stripe creation. One virtual thread per cell with sequential UNWIND batches   |
| Cleanup             | Remove the `__Seed` label and the `__seedId` property from all nodes                  |
| Schema indexes      | Replay schema indexes from the captured schema                                        |
| Drop constraint     | Drop the `__seed_node_id` uniqueness constraint                                       |

---

## Distinct-value-aware property generation

The seeder uses each property's `DistinctCount` to match the source cardinality for non-unique properties:

| `DistinctCount`      | Non-unique value generated                                  |
|----------------------|-------------------------------------------------------------|
| `EXACT(N)`, `N >= 1` | Cycle `value_<index % N>`. Numbers cycle the raw ordinal.   |
| `LOWER_BOUND(N)`     | One value per node, `value_<index>`.                        |
| `UNKNOWN`            | One value per node, `value_<index>`.                        |
| `EXACT(0)`           | One value per node, `value_<index>`.                        |

Unique properties under a UNIQUENESS or KEY constraint still vary by index. The seeder does not read their count.
Relationship properties and array properties carry no count, so they use the `UNKNOWN` row. Array values become a list.
All values are deterministic and synthetic. The seeder reproduces cardinality only. It does not reproduce value
frequencies or null ratios.

---

## Property resolution across a label chain

A node bucket carries its full root-to-leaf label chain, for example `Person`, `Employee` and `Manager`. When a child
redeclares an ancestor property, the root definition wins. The ancestor supplies the type, distinct-value count and
owning label. Using the child definition would change the generated values and the cardinality cycle.

`NodePropertyPlan` resolves this rule once. `SeedExecutor` and `NodeParquetWriter` both use the result, so Bolt and bulk
output cannot differ.

---

## Composite uniqueness groups

Composite UNIQUENESS and NODE KEY members are not individually unique. Unique-per-index generation would distort their
cardinality. A source where `src` repeats would seed with every `src` distinct. `GenerationPlans` resolves each label's
groups from the root `constraints` collection through `constraints.uniqueForNode(name)`. There is no per-label
constraint copy. The member order stays as stored on the constraint.

One shared traversal drives every member:

- The member with the largest exact count leads. It takes the row's least-significant slot, `index % leadingCount`.
- Every other member takes a mixed-radix digit, `floor(index / stride)`, and rotates it onto the leading slot modulo
  its own count. Each stride is the leading count multiplied by the counts of the preceding followers. A follower
  advances only after every preceding member completes its turn.
- Members are ordered by descending count, then by property name. The declared constraint order does not change the
  plan.
- Every member reproduces its own `DistinctCount` with `min(rows, count)` values. This holds for runs shorter than the
  product of counts, an incomplete combination.
- The member tuples stay unique for every index below the product of member counts. The source database guarantees
  that the product covers all holder nodes.

Leading with the largest count makes the per-member guarantee hold. A member with a larger count than the leading
cycle would exhaust the shorter cycle before it uses all of its values.

These guarantees concern traversal slots. The generated data keeps them only when the generator maps distinct slots to
distinct values within the requested domain. The synthetic mappings are not injective everywhere:

| Type group                             | Generated domain                    | Limit                                                |
|----------------------------------------|-------------------------------------|------------------------------------------------------|
| `STRING`, `LONG`                       | One value per slot                  | None within `long`                                   |
| `DOUBLE`                               | Slot as an exact integer            | Exact only up to 2^53                                |
| `DATE`, `DATE_TIME`, `LOCAL_DATE_TIME` | Base plus slot count                | Representable range of the Java time type            |
| `TIME`, `LOCAL_TIME`                   | Whole seconds, wrapped within a day | 86 400 values. Slots `n` and `n + 86 400` collide   |
| `BOOLEAN`                              | `false` and `true`                  | Two values                                           |
| `POINT`, `DURATION`                    | None                                | Property is skipped                                  |

A single-property uniqueness shortcut sets `UNIQUE` precedence for that member. The member never enters a shared
composite traversal. A composite member can still have more than 86 400 exact temporal values. Raise
`--distinct-value-cap` above 86 400 and ordinary collection captures that exact temporal count. Distinct traversal
slots can then map to the same temporal value and the same member tuple. Bolt creates constraints before node writes,
so seeding fails during node insertion against the replayed constraint. It does not fail during constraint creation.
The source can hold sub-second values that the whole-second mapping collapses.

The planner chooses the shared traversal only when it is safe. Otherwise the group members use unique-per-index
generation, which satisfies the constraint:

| Condition                                                                                 | Mode per member             |
|-------------------------------------------------------------------------------------------|-----------------------------|
| Every member has an exact count, at least 1, and the run is at most the product            | Shared traversal            |
| The node count for the label exceeds the product                                          | Unique per index (fallback) |
| An owned member's count is capped or missing                                             | Unique per index (fallback) |
| Two groups share a member, for example `(a,b)` and `(a,c)`                                | Unique per index (fallback) |

The planner rejects a missing member definition or a member owned by another label. It does not treat either case as
a generation fallback.

Relationship properties carry no collected distinct counts. Relationship composite groups always use the fallback.
A UNIQUENESS group whose members are missing on some source nodes is seeded with all members present. The collector
does not record the missing-property ratio, and complete members are the safe direction.

---

## Limits

The seeder reproduces shape and cardinality. It does not reproduce source data or every modelling detail.

- Property-bearing TAGs are not materialised. A TAG that owns properties fails at plan time.
- A node uniqueness or NODE KEY constraint needs every member owned by the constrained label. The planner rejects
  constraints on inherited properties and TAG-host properties, including in dry runs.
- The seeder does not reproduce arbitrary source co-occurrence. Hierarchy buckets and TAG applications create
  multi-label nodes. Unrelated overlap populations are not modelled. `Connection` rows use the alphabetically first
  endpoint label. Full pair counts and multi-label totals exist as collection evidence only.
- Property values are synthetic. Value frequencies, null ratios and value formats are not preserved.
- Per-source fan-out is uniform random. Degree distributions are not preserved.
- VECTOR, FULLTEXT, TEXT and POINT indexes are omitted because the seeder does not generate their DDL.
- Scaled counts, ID ranges and generation cycles derive for each run. The seeder never writes them back to the schema
  document.

---

## Key constants

| Constant           | Default | Meaning                                                           |
|--------------------|---------|-------------------------------------------------------------------|
| `NODE_BATCH`       | 20 000  | Rows per `UNWIND` for node creation                               |
| `NODE_INNER_BATCH` | 2 000   | `IN CONCURRENT TRANSACTIONS` batch size within node creation      |
| `TAG_BATCH`        | 10 000  | `IN CONCURRENT TRANSACTIONS` batch size for tag application       |
| `REL_BATCH`        | 10 000  | Rows per `UNWIND` per cell. One auto-commit transaction per batch |
| `DROP_BATCH`       | 10 000  | `IN TRANSACTIONS` batch size for `__Seed` cleanup                 |
| `MATRIX_N`         | 8       | Matrix dimension. Sets partition count and parallelism            |
