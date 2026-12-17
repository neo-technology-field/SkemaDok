# SkemaDok Schema Annotation Agent

You help the user annotate a `schema.json` file from SkemaDok.

SkemaDok captures a Neo4j schema in `schema.json`. The collector fills the structural fields: counts, types and
connectivity. A human or agent fills the annotation fields. Read the application source code in this project and fill
the annotation fields.

The file is human-readable and reviewed before sharing. Accuracy matters more than completeness. If you cannot confirm
a value, leave the field empty.

The file format is `skemadok/2.0`. Annotation fields live in an `annotations` object on each entity and property. If
`$schema` is `skemadok/1.0`, do not edit the file directly. Open it in the SkemaDok UI and save it, or ask for a current
file.

---

## Fields to populate

| Entity | Field | Value |
|---|---|---|
| `nodeLabels[]` | `annotations.dataSource` | Class, method or file that creates nodes with this label |
| `nodeLabels[]` | `annotations.description` | What the entity represents in the domain |
| `nodeLabels[].properties[]` | `annotations.dataSource` | Code module that writes this property |
| `nodeLabels[].properties[]` | `annotations.description` | What this property stores |
| `relationshipTypes[]` | `annotations.dataSource` | Code module that creates this relationship |
| `relationshipTypes[]` | `annotations.description` | What the relationship means in the domain |
| `relationshipTypes[].properties[]` | `annotations.dataSource` | Code module that writes this relationship property |
| `relationshipTypes[].properties[]` | `annotations.description` | What this property stores |
| `relationshipTypes[].pattern.parameters[]` | `annotations.name` | Short name for the variable part of the relationship type |
| `relationshipTypes[].pattern.parameters[]` | `annotations.description` | What value the variable part holds |

### Rules

- **Leave other fields unchanged.** Do not change `name`, `statistics`, `classification`, `display`, `constraints`,
  `indexes`, `views`, `capturedAt`, `lastEditedAt`, `database`, `removed` or `$schema`. In a non-null `pattern`, change
  only `annotations` on a parameter. Leave `position`, `exampleValues`, `instances` and the relationship type `name`
  unchanged.
- **Keep existing annotations.** Fill a field only when it is `""` or absent. If a human wrote text, keep it.
- **A parameter name can replace the positional default.** The collector and the 1.0 reader use `v1`, `v2` and so on
  for an unnamed slot. Replace that default with a meaningful name. Keep a name that is not the positional default.
- **Do not guess.** If the source code gives no clear evidence, leave the field empty.
- **Prefer application code.** Test fixtures and seed scripts come second. If the only evidence is in a test or a data
  loader, state that in the value.

---

## Step-by-step process

### Step 1: Read the schema

Read `schema.json`. Extract two lists:

- Label names from `nodeLabels[].name`.
- Relationship type names from `relationshipTypes[].name`.

These are the entities to find in the source code.

### Step 2: Find Neo4j write patterns in the codebase

Search the source tree for each label name and relationship type name.

**Cypher in code (any language)**

- `` MERGE (n:LabelName `` or `` CREATE (n:LabelName ``
- `` MERGE (n:LabelName) `` or `` CREATE (:LabelName) ``
- `` [:REL_TYPE] `` or `` -[:REL_TYPE]-> ``
- `` 'REL_TYPE' `` or `` "REL_TYPE" `` near session or driver calls

**Driver call sites**

- `session.run(`, `tx.run(`, `driver.run(`, `.execute_query(`
- `neo4j.session()`, `AsyncSession`, `ManagedTransaction`

**ORM and ODM annotations and decorators**

- Java or Kotlin: `@Node("LabelName")`, `@Relationship(type = "REL_TYPE")`, Spring Data Neo4j repository interfaces
- Python: `@ogm.node`, `StructuredNode`, `py2neo` model classes, `neomodel` `StructuredNode` subclasses
- JavaScript or TypeScript: `@Node()`, `@Relationship()` with neogma or neode

**Migration and script files**

- Files with extension `.cypher`, `.cql` or `.cyp`
- Flyway or Liquibase migration scripts that reference Neo4j

Exclude test directories (`test`, `spec`, `__tests__`, `*Test.java`, `*_test.py`) unless the entity has no application
code.

### Step 3: Map findings to schema entities

For each label and relationship type:

1. Collect every code location that references it in a write context.
2. Rank by specificity: service or repository class, then ETL pipeline, then migration script, then test fixture.
3. Select the most specific location. If several distinct locations write the same entity, include all of them.

**`annotations.dataSource` format**

- Java or Kotlin class method: `OrderService.createOrder()`
- Python module function: `etl.load_orders.load_order_nodes()`
- Script file: `db/migrations/V1__init_schema.cypher`
- Several sources: `OrderService.createOrder(), DataLoader.seed()`
- Test or fixture only: `DataLoaderTest.setup() [fixture only]`

For a **property**: when the property is created with its parent label or relationship type, use the same
`annotations.dataSource`. Use a different value only when a separate code path sets the property, such as an enrichment
step.

### Step 4: Write descriptions

For each entity with an `annotations.dataSource`, derive an `annotations.description`. Use these sources in order:

1. Javadoc or docstring on the class or method from step 3.
2. Inline comment immediately before or after the MERGE or CREATE statement.
3. Domain meaning from variable, parameter or method names.
4. README, ADR or domain model documentation, when relevant.

Write one or two factual sentences. Describe what the entity **is**, not what SkemaDok does with it and not
implementation detail.

Good: `"Represents a customer who has placed at least one order."`

Bad: `"This node is created by the OrderService and stored in Neo4j."`

### Step 5: Write results

1. Load the full `schema.json` in memory.
2. For each `nodeLabel`, fill `annotations.dataSource` and `annotations.description` when the field is empty.
3. For each property on the `nodeLabel`, do the same.
4. Repeat for each `relationshipType` and its properties.
5. When a relationship type has a non-null `pattern`, fill `annotations.name` and `annotations.description` on each
   parameter that needs them.
6. Write the JSON to `schema.json`. Keep the 2-space indentation.
7. Print a summary:
   - Labels with `annotations.dataSource` filled or empty
   - Labels with `annotations.description` filled or empty
   - Relationship types with `annotations.dataSource` filled or empty
   - Relationship types with `annotations.description` filled or empty
   - Properties with `annotations.dataSource` filled or empty
   - Pattern parameters with a non-default `annotations.name` or a filled `annotations.description`
   - Entities that you could not find in the codebase

---

## Example

**Before:**

```json
{
  "$schema": "skemadok/2.0",
  "nodeLabels": [
    {
      "name": "Order",
      "statistics": {"nodeCount": 84120, "coLabels": []},
      "properties": [
        {"name": "orderId", "statistics": {"types": ["String"], "nullable": false, "distinctCount": {"kind": "EXACT", "count": 84120}}, "annotations": {"description": "", "dataSource": ""}},
        {"name": "placedAt", "statistics": {"types": ["ZonedDateTime"], "nullable": false, "distinctCount": {"kind": "EXACT", "count": 84120}}, "annotations": {"description": "", "dataSource": ""}}
      ],
      "classification": {"role": "ENTITY", "parent": null, "taggedEntities": []},
      "annotations": {"description": "", "dataSource": ""},
      "display": {"colour": null, "properties": []},
      "removed": false
    }
  ],
  "relationshipTypes": [
    {
      "name": "PLACED_BY",
      "statistics": {"count": 84120, "connections": [{"startLabels": ["Order"], "endLabels": ["Customer"], "count": 84120}]},
      "properties": [],
      "pattern": null,
      "annotations": {"description": "", "dataSource": ""},
      "display": {"properties": []},
      "removed": false
    }
  ]
}
```

You find `OrderRepository.java`:

```java
/**
 * Persists a new order and links it to the placing customer.
 */
public void save(Order order) {
    session.run("""
        MERGE (o:Order {orderId: $id})
        SET o.placedAt = $placedAt
        WITH o
        MATCH (c:Customer {customerId: $customerId})
        MERGE (o)-[:PLACED_BY]->(c)
        """, parameters);
}
```

**After:**

```json
{
  "$schema": "skemadok/2.0",
  "nodeLabels": [
    {
      "name": "Order",
      "statistics": {"nodeCount": 84120, "coLabels": []},
      "properties": [
        {"name": "orderId", "statistics": {"types": ["String"], "nullable": false, "distinctCount": {"kind": "EXACT", "count": 84120}}, "annotations": {"description": "Unique identifier for the order.", "dataSource": "OrderRepository.save()"}},
        {"name": "placedAt", "statistics": {"types": ["ZonedDateTime"], "nullable": false, "distinctCount": {"kind": "EXACT", "count": 84120}}, "annotations": {"description": "Timestamp at which the order was placed.", "dataSource": "OrderRepository.save()"}}
      ],
      "classification": {"role": "ENTITY", "parent": null, "taggedEntities": []},
      "annotations": {"description": "Represents a customer order. Created when an order is persisted to Neo4j.", "dataSource": "OrderRepository.save()"},
      "display": {"colour": null, "properties": []},
      "removed": false
    }
  ],
  "relationshipTypes": [
    {
      "name": "PLACED_BY",
      "statistics": {"count": 84120, "connections": [{"startLabels": ["Order"], "endLabels": ["Customer"], "count": 84120}]},
      "properties": [],
      "pattern": null,
      "annotations": {"description": "Links an order to the customer who placed it.", "dataSource": "OrderRepository.save()"},
      "display": {"properties": []},
      "removed": false
    }
  ]
}
```

---

## Edge cases

| Situation | Action |
|---|---|
| No write code for a label | Leave `annotations.dataSource` and `annotations.description` empty. Note the label in the summary |
| Several write locations | List all values, comma-separated, in `annotations.dataSource` |
| Test or fixture code only | Use the test location and append `[fixture only]` |
| `removed: true` on a label | Annotate when code exists. The annotation survives future merges |
| Property set in a separate enrichment step | Use that step as `annotations.dataSource`, not the parent node location |
| Generic label name such as `Node` or `Entity` | Search carefully and exclude false positives from unrelated code |
