<p align="center">
  <img src="docs/logo.svg" width="96" alt="SkemaDok logo">
</p>

# SkemaDok

Neo4j schema analyser and documentation builder.

SkemaDok captures the schema of a live Neo4j database as a portable JSON file. You annotate the file in a browser-based
editor, then generate documentation in AsciiDoc, Markdown, HTML or DOCX with diagram images.

The `schema.json` file is plain, human-readable JSON. Customers can review exactly what they share before they give it to you.

Use `schemas/schema-demo.json` to try the UI and the generators. The images in this readme come from that file.

---

## How it works

1. **Customer step:** run the collector JAR against the database. It writes `schema.json`. Nothing leaves the machine
   automatically. The customer reviews the file and sends it to you.
2. **Annotation step:** open `schema.json` in the SkemaDok UI. Describe entities and properties, and arrange them into
   named views on a graph canvas.
3. **Generation step:** the UI or the CLI turns the annotated schema and the view diagrams into a documentation package.

The collector needs read access only and runs read transactions. The annotation data lives in the same JSON file.

---

## Schema file versions

Every schema file starts with a `$schema` marker. The format `skemadok/2.0` is one nested document. Collected facts sit
under `statistics`, the manual classification under `classification`, free text under `annotations` and canvas
presentation under `display`. A relationship family adds an optional `pattern`. Constraints and indexes are root arrays.

SkemaDok reads `skemadok/1.0` and `skemadok/2.0` through a registry keyed by the exact marker. A missing marker, an
unknown token or a newer format fails with the file path, the supplied token and the supported versions.

When the collector opens a 1.0 file, it converts the file to the current model in memory. The source file stays
unchanged. Read operations and dry runs leave the file alone. Only an explicit write changes a file:

- UI Save writes the full current document to the opened file.
- `merge` writes its output file.
- `collect` writes its output file.

The UI server returns 2.0 from GET and accepts 2.0 on PUT. A 1.0 body returns HTTP 400.

Migration keeps annotations, classification, views, colours, positions, waypoints and timestamps. A missing distinct
count becomes `UNKNOWN`. A capped count becomes `LOWER_BOUND`. An uncapped count becomes `EXACT`, including zero.
Migration does not invent overlap counts.

Save writes to a temporary sibling file and then replaces the target with an atomic move. A failed encode, permission
change or replacement keeps the existing file intact. Save is not a backup, a lock or a conflict-resolution mechanism.
Two writers still end with the last writer's version.

See [docs/architecture.md](docs/architecture.md#3-the-schema-document) for the format and boundary rules.

---

## Collecting the schema

Download `skemadok-collector-0.7.0-SNAPSHOT.jar` and give it to the customer, or run it yourself:

```bash
java -jar skemadok-collector-0.7.0-SNAPSHOT.jar collect \
  --uri bolt://localhost:7687 \
  --username neo4j \
  --password \
  --output schema.json
```

`--password` without a value prompts interactively. The password never appears in shell history.

For an SSO-protected instance, pass a bearer token instead of a username and password:

```bash
java -jar skemadok-collector-0.7.0-SNAPSHOT.jar collect \
  --uri neo4j+s://xxxxx.databases.neo4j.io \
  --token eyJhbGci... \
  --output schema.json
```

`--token` and `--username`/`--password` are mutually exclusive.

The collector uses native Neo4j procedures only: `CALL db.schema.*`, `SHOW INDEXES` and `SHOW CONSTRAINTS`. It uses no
APOC and writes no data.

### Create a read-only user

In production, use a read-only database user:

```cypher
CREATE USER skemadok SET PASSWORD 'change-me' CHANGE NOT REQUIRED;
GRANT ROLE reader TO skemadok;

-- SHOW INDEXES and SHOW CONSTRAINTS need an extra privilege in Neo4j 5.x
GRANT SHOW INDEX ON DATABASE * TO reader;
GRANT SHOW CONSTRAINT ON DATABASE * TO reader;
```

### Collected data

- Labels, node counts and co-label names.
- Relationships, including start and end labels, pair counts and properties.
- Properties and types per label and relationship type.
- Distinct-value counts per scalar node property, per owning label.
- Constraints.
- Indexes, including usage counts.

#### Distinct-value counts

For each scalar node property, the collector records how many distinct non-null values it has. It records per label
that owns the property. It records the count only. No customer property value reaches `schema.json`.

Collection runs by default. `--no-distinct-value-counts` turns it off and writes `{"kind": "UNKNOWN"}` for each
property. `--distinct-value-cap` (default `1000`) bounds the query. A count at or below the cap is exact. A property
with more distinct values is reported as `{"kind": "LOWER_BOUND", "count": 1000}`.

Single-property node `UNIQUENESS` and `NODE KEY` constraints supply an exact count without the capped query.
Composite uniqueness and node-key groups carry an exact tuple count in `statistics.tupleDistinctCount` on the root
constraint. See [docs/architecture.md](docs/architecture.md#distinct-value-counts) for the rules.

Coverage limits:

- A property on several labels has one count per owning label. An inferred `TAG` owns no properties.
- Array-typed properties are skipped.
- Relationship-type properties have no count. Their types come from a sample of 1000 relationships.
- The document carries no value frequency distribution and no null ratio. `nullable` is a boolean.
- A failed count aborts the collection.

#### Parameterised relationship types

A heuristic groups relationship types that differ only in variable parts of the name. The group needs at least the
configured minimum number of instances, ten by default. With `--group-threshold 2`, for example, `REL_2026_04` and
`REL_2026_05` become one family with a `v1` placeholder. You can rename the placeholder in the UI.

Generic relationship bases stay ungrouped by default, even above the threshold: `PART_OF`, `IS_PART_OF`, `HAS_PART`,
`BELONGS_TO`, `CONTAINS`, `COMPOSED_OF`, `CONSISTS_OF`, `INCLUDES`, `MEMBER_OF`, `IS_MEMBER_OF`, `HAS_MEMBER`,
`CHILD_OF`, `PARENT_OF`, `SUBCLASS_OF`, `INSTANCE_OF`, `IS_A`, `EXTENDS`, `IMPLEMENTS`, `BROADER`, `NARROWER`,
`CONNECTED_TO`, `CONNECTS_TO`, `RELATED_TO`, `ASSOCIATED_WITH`, `REFERENCES`, `REFERS_TO`, `LINKS_TO`, `DEPENDS_ON`,
`REQUIRES`, `USES`, `OWNS` and `MANAGES`. `--group-exempt PART_OF,MEMBER_OF` replaces the list with your own. An
empty value disables exemptions. `--group-allow PART_OF` removes a base from the effective list so it can group
again, for example when `PART_OF_2020` to `PART_OF_2031` really do vary by year.

![Relation with parameters](docs/rel_parameters.png)

---

## Annotating the schema

If you have the application source code, an LLM can fill parts of the annotation. See
[docs/annotate-schema-prompt.md](docs/annotate-schema-prompt.md).

```bash
java -jar skemadok-0.7.0-SNAPSHOT.jar ui --schema schema.json
```

Open `http://localhost:8282` in a browser. The UI has three sections.

### Metadata

Browse every node label and relationship type. Write a description and a data-source note for each entity and each
property.

![Metadata view](docs/Metadata.png)

### Views

Arrange labels on a canvas as named, focused diagrams. Drag labels from the picker onto the canvas. Relationship edges
appear when both endpoint labels are visible. Annotate nodes in the side panel and add a view description.

![Views canvas](docs/View.png)

#### Tags

Labels with the `TAG` role, such as `Private` and `Public` in the screenshot, render as chips inside their host node.
They stay visible without taking their own node space. RBAC labels are a typical example.

#### Hierarchy

A hierarchy child carries `classification.parent`, for example `Bot` with parent `User`. Choose a hierarchy mode in
the canvas toolbar:

| Mode  | Display                                                       |
|-------|---------------------------------------------------------------|
| None  | Each label is a flat node.                                    |
| Edges | Dashed arrows point from child to parent.                     |
| Boxes | Child nodes render inside the parent box. Nested chains nest. |

### Generate

Select a format, preview each view diagram and download the documentation package.

![Generate view](docs/Generate.png)

| Format   | Notes                                                           |
|----------|-----------------------------------------------------------------|
| AsciiDoc | Renders with Asciidoctor. Converts to HTML or PDF.              |
| Markdown | GitHub-flavoured. Works in Confluence, Notion and similar tools. |
| HTML     | Self-contained file. Opens in a browser or imports into Google Docs. |
| DOCX     | Microsoft Word and Google Docs.                                 |

AsciiDoc and Markdown downloads contain a zip with the document and a `views/` folder of PNG diagrams. HTML and DOCX
downloads are single self-contained files. The page also has copy buttons for individual sections.

---

## Merge a new schema snapshot

When the data model changes, merge a new snapshot into the annotated file:

```bash
java -jar skemadok-0.7.0-SNAPSHOT.jar merge \
  annotated-schema.json new-snapshot.json
```

The merger adds new labels and relationship types, updates counts, property types and connectivity, and keeps your
annotations. It preserves `classification` as one tuple: `role`, `parent` and `taggedEntities`.

A deliberate clear stays cleared. An empty description, a null parent or an empty host list supersedes the snapshot.
New labels take the roles that the collector inferred from the snapshot. Existing labels keep their role and
classification until you change them in the UI.

The merger matches property annotations by name on the same entity. If the snapshot drops a property that carries a
description or data source, the merge fails and lists the conflict. It does not move the annotation to another label.

A label or relationship type that is absent from the snapshot stays in the file with `"removed": true`. Its
annotations, colours and canvas positions stay available when the entity returns.

---

## Generate documentation from the CLI

The full app JAR can generate documentation without a web server. Diagram images require the UI:

```bash
java -jar skemadok-0.7.0-SNAPSHOT.jar generate \
  --schema schema.json --format asciidoc --output schema-doc.adoc

java -jar skemadok-0.7.0-SNAPSHOT.jar generate \
  --schema schema.json --format markdown --output schema-doc.md

java -jar skemadok-0.7.0-SNAPSHOT.jar generate \
  --schema schema.json --format html --output schema-doc.html

java -jar skemadok-0.7.0-SNAPSHOT.jar generate \
  --schema schema.json --format docx --output schema-doc.docx
```

The **Download** button in the UI does the same and adds canvas diagram images.

---

## Rebuild a database from a schema file

The `seed` subcommand materialises a Neo4j database from a captured `schema.json`. Use it to iterate locally without
another collection run against the source system.

```bash
java -jar skemadok-0.7.0-SNAPSHOT.jar seed schema.json \
  --uri bolt://localhost:7687 --username neo4j --password \
  --scale 0.001 --drop
```

The seeder reproduces:

- Node labels, relationship types and scaled node and relationship counts.
- Hierarchy buckets and TAG labels on their host nodes.
- Supported constraints and RANGE indexes.
- Parameterised relationship family instances.
- Property cardinality from captured distinct-value counts.

The seeder produces synthetic values. It does not reproduce source values, value frequencies, null ratios, degree
distributions or arbitrary multi-label overlap. The type domain also limits some composite groups. The seeder skips
VECTOR, FULLTEXT, TEXT and POINT indexes. A node uniqueness or NODE KEY constraint needs every member to be owned by
the constrained label. The planner rejects constraints on inherited properties, TAG-host properties and property-bearing
TAGs before it writes anything.

See [docs/seeding.md](docs/seeding.md) for generation rules, composite uniqueness handling and the full list of limits.

Use `--dry-run` to print the scaled plan without writes. Use `--scale 10` to inflate counts for stress tests. Use
`--skip-indexes` to omit non-key indexes on large runs.

The full app JAR ships this command. The customer collector JAR does not.

---

## Bulk-load a database from a schema file

When Bolt seeding is too slow, use `seed-bulk`. It writes Parquet files and lets `neo4j-admin database import full`
load them. The export step needs no live database connection.

```bash
java -jar skemadok-0.7.0-SNAPSHOT.jar seed-bulk schema.json \
  --scale 10 --output-dir ./neo4j-import
```

The output directory contains the Parquet files and two shell scripts:

- `import.sh` uses a standalone `neo4j-admin` installation and `$IMPORT_DIR/nodes/*.parquet` wildcards.
- `import-docker.sh` runs `docker exec` in a Neo4j container. Mount the import directory at `/import`.

Both scripts declare `DATABASE`, `IMPORT_DIR` and `CONTAINER` at the top.

The command also prints an import quick reference:

```
neo4j-admin database import full \
  --nodes=./neo4j-import/nodes/*.parquet \
  --relationships=./neo4j-import/relationships/*.parquet \
  --database=neo4j \
  --overwrite-destination
```

`--database` sets the database name in the scripts. `--dry-run` prints the scaled plan without files. The property,
tag, topology and degree limits of `seed` apply here as well.

---

## Two JARs

| JAR                                      | Size   | Purpose                                                       |
|------------------------------------------|--------|---------------------------------------------------------------|
| `skemadok-collector-0.7.0-SNAPSHOT.jar`  | ~10 MB | Schema capture only. Give this file to customers.             |
| `skemadok-0.7.0-SNAPSHOT.jar`            | ~48 MB | Full app: collect, merge, UI, generation, seeding and bulk export. |

---

## Build from source

Java 21 or later is required.

```bash
# Full build. Installs Node 20, builds the Vue app and packages both JARs.
mvn package -DskipTests

# Full build with tests. Needs Docker for Testcontainers.
mvn verify
```

Output:

- `collector/target/skemadok-collector-0.7.0-SNAPSHOT.jar`
- `app/target/skemadok-0.7.0-SNAPSHOT.jar`

The frontend dev server proxies `/api` to Spring on `:8282`:

```bash
cd app/src/main/frontend
npm install
npm run dev        # Vite on :5173
```
