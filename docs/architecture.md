# SkemaDok Architecture

## Contents

1. [Module structure](#1-module-structure)
2. [Two executables](#2-two-executables)
3. [The schema document](#3-the-schema-document)
4. [Schema file boundary](#4-schema-file-boundary)
5. [Collector design](#5-collector-design)
6. [Merger design](#6-merger-design)
7. [Spring Boot application](#7-spring-boot-application)
8. [REST API](#8-rest-api)
9. [Frontend integration](#9-frontend-integration)
10. [Build pipeline](#10-build-pipeline)

---

## 1. Module structure

This is a Maven multi-module project. Dependencies point one way. `collector` and `app` depend on `core`. They share no
code with each other.

```
skemadok/
├── core/       Domain model, temporary domain evidence, property ownership,
│               versioned file boundary, SchemaCollector and CollectCommand
├── collector/  Thin fat JAR (~10 MB): plain main(), no Spring, no web server
└── app/        Full fat JAR (~48 MB): Spring Boot, Tomcat, Vue SPA, merger, seeder,
                bulk export, document generators
```

`core` has no Spring dependencies. The shared domain model and temporary domain evidence live in `core/.../model`.
Row adaptation, collection assembly and the mutable per-label builder live in `core/.../collector`. Schema version
detection, readers and writing live in `core/.../schemafile`. Application-only concerns stay in `app`: merge in
`app/.../merge`, shared seed types and helpers in `app/.../generation`, live seeding in `app/.../seeder`, Parquet
export in `app/.../bulk`, document generation options and results in `app/.../generator`, and HTTP request and
response types in `app/.../server`.

The no-I/O rule applies to `core/.../model`. That package imports no Spring type, Neo4j driver record, filesystem path
or HTTP type. This keeps the model usable from both the thin collector and the full application. The `schemafile`
boundary and the CLI use filesystem types, and the collector adapter decodes driver records. Those dependencies stay
outside the model package.

---

## 2. Two executables

### Collector JAR

`CollectorApplication.main()` constructs the shared `SchemaFiles` boundary. It instantiates `CollectCommand` directly
with `new` and hands the command to picocli:

```
CollectorApplication.main()
  → new CommandLine(new CollectorCommand(), factory).execute(args)
```

No Spring context starts. The process exits after the command completes. `MergeCommand` is not part of the collector
JAR.

### Full app JAR

`SkemaDokApplication.main()` inspects `args` before Spring starts:

```
SkemaDokApplication.main()
  ├── "ui" in args  → WebApplicationType.SERVLET  (Tomcat starts on :8282)
  └── anything else → WebApplicationType.NONE      (no web server; process exits after command)
```

`SkemaDokApplication.commandLineRunner` builds a picocli `IFactory`. The factory resolves `@Command` classes as Spring
beans so they can use `@Autowired`. It falls back to the picocli default factory for internal types. The factory must be
an anonymous class because `IFactory.create()` is generic and cannot be a lambda.

`AppConfig` registers the shared `CollectCommand` and the app's `MergeCommand` as explicit `@Bean` methods. Neither
class carries Spring annotations. `AppConfig` is the only container binding for these commands.

---

## 3. The schema document

`SchemaDocument` is the handoff artefact between the customer and the user. It is also the in-memory model for every
consumer. The file format version is not part of the model. `$schema` belongs to the file envelope, and the writer
supplies it. A document read from a 1.0 file and a document read from a 2.0 file have the same Java type and the same
nested fields.

### 3.1 JSON shape

Every persisted record has one owner. Collected facts sit under `statistics`, manual text under `annotations`, the
classification choice under `classification`, and canvas presentation under `display`.

```json
{
  "$schema": "skemadok/2.0",
  "capturedAt": "2026-11-03T10:00:00Z",
  "lastEditedAt": "2026-11-03T11:00:00Z",
  "database": {"address": "bolt://localhost:7687", "name": "neo4j", "version": "5.26.0"},
  "nodeLabels": [
    {
      "name": "Person",
      "statistics": {"nodeCount": 42000, "coLabels": ["Employee"]},
      "properties": [
        {
          "name": "id",
          "statistics": {"types": ["Long"], "nullable": false,
                         "distinctCount": {"kind": "EXACT", "count": 42}},
          "annotations": {"description": "", "dataSource": ""}
        }
      ],
      "classification": {"role": "ENTITY", "parent": null, "taggedEntities": []},
      "annotations": {"description": "", "dataSource": ""},
      "display": {"colour": null, "properties": ["id"]},
      "removed": false
    }
  ],
  "relationshipTypes": [
    {
      "name": "WORKS_IN",
      "statistics": {"count": 5000, "connections": [
        {"startLabels": ["Person"], "endLabels": ["Department"], "count": 5000}
      ]},
      "properties": [],
      "pattern": null,
      "annotations": {"description": "", "dataSource": ""},
      "display": {"properties": []},
      "removed": false
    }
  ],
  "constraints": [],
  "indexes": [],
  "views": []
}
```

- Typed collections are arrays. The backing maps in `NodeLabels`, `RelationshipTypes`, `Properties` and `Constraints`
  are private and never serialised.
- Every record component is emitted, including nulls, false values and empty arrays. A known distinct count carries
  `count`. `UNKNOWN` has no `count`.
- Constraint and index targets keep the entity kind and the full name list. A node label and a relationship type with
  the same name stay separate entities.
- A relationship family adds `pattern` with ordered parameters and observed instances. A plain relationship has
  `pattern: null`. The displayed name is derived, not stored.
- Views keep layout fields, name-keyed memberships and edge-waypoint keys. Views can refer to removed or absent schema
  objects. A label or relationship type can appear in several views.
- Merge never deletes an entity. An absent entity stays with `removed: true`, so its annotations and canvas positions
  survive a temporary disappearance and return when the entity reappears.

### 3.2 Ownership

| Data | Owner | Persisted | Recollection rule |
|---|---|---|---|
| Label identity, node count and co-label names | `NodeLabel.name`, `LabelStatistics` | Yes | Replace from collection |
| Property types, nullable and distinct count | `PropertyStatistics` | Yes | Replace from collection |
| Role, parent and tag hosts | `LabelClassification` | Yes | Preserve the classification as one tuple |
| Description and data source | `Annotations` on the object | Yes | Preserve, including deliberate clears |
| Colour and displayed property names | `LabelDisplay` and `RelationshipDisplay` | Yes | Preserve |
| Relationship count and connections | `RelationshipStatistics` | Yes | Replace from collection |
| Family parameters, examples and instances | `RelationshipPattern` and `TypeParameter` | Yes | Replace observed parts. Preserve parameter annotations by position |
| Constraint definition and tuple count | `ConstraintDefinition` and `ConstraintStatistics` | Yes | Replace from collection |
| Index metadata | `SchemaIndex` | Yes | Replace from collection |
| Views, memberships, positions, waypoints, zoom and pan | `ViewDefinition` and `CanvasLayout` | Yes | Preserve |
| Removed status | Label and relationship document state | Yes | Set by merge. Clear on a live reappearance |
| Full pair counts, multi-label totals and inference inputs | `LabelEvidence` and `LabelEvidenceSet` | No | Build during collection, then drop |
| Scaled counts, ID ranges and generation cycles | `SeedPlan` and `NodeIdRange` | No | Derive for each run |

A classification can stay incomplete while the user edits it. Loading and migration do not require the parent to exist
or the hosts to be entity labels. The seeder checks seedability before it writes a database or creates a Parquet output
directory. The checks cover hierarchy chains, tag hosts, TAG-owned properties and constraint ownership.

### 3.3 Distinct counts

A property's `statistics.distinctCount` has one of three forms:

| JSON | Meaning |
|---|---|
| `{"kind": "UNKNOWN"}` | Not collected, disabled or impossible to count |
| `{"kind": "EXACT", "count": N}` | Exactly `N` distinct values, including `N = 0` |
| `{"kind": "LOWER_BOUND", "count": N}` | At least `N`. The capped query stopped at the cap |

`UNKNOWN` has no count. Zero is a real value, not an absence. The seeder treats zero as a fallback case and does not
delete the property.

### 3.4 One constraint definition

The root `constraints` array is authoritative. Each `ConstraintDefinition` owns the constraint name, canonical known
type or original unknown string, entity target, ordered member properties and optional tuple statistics. `Constraints`
offers name lookup and entity-kind lookups such as `forNode`, `forRelationship`, `uniqueForNode` and
`uniqueForRelationship`. Those queries return the stored definitions, not reconstructed copies.

A composite uniqueness or node-key group is not copied onto its label. The tuple count lives in the defining
constraint's `statistics.tupleDistinctCount`. The seeder and generators read it there. Member order is preserved.
Unknown constraint types stay in the document and appear in the drift report.

### 3.5 Format validity and seedability

A document passes two separate checks before use.

1. Format validity: the HTTP write path (`PUT /api/schema`) enforces it. Any correctly shaped 2.0 document saves.
2. Seedability: `SeedPlanner` enforces it before a seed or bulk export. Dry runs also fail on an unseedable document.

---

## 4. Schema file boundary

All schema file access goes through `SchemaFiles`. This includes the UI, `merge` (both inputs), `seed`, `seed-bulk`,
`generate` and both `collect` paths. No consumer opens a schema with its own
`ObjectMapper.readValue(..., SchemaDocument.class)` call. No consumer can bypass version handling.

### 4.1 Read a schema file

The boundary parses the envelope first. The envelope must carry a textual `$schema`. `SchemaFiles` looks up the exact
token in an explicit registry. `SchemaFiles.standard` registers two readers:

| Version | Reader | Result |
|---|---|---|
| `skemadok/1.0` | `SchemaV1Reader` | Maps the 1.0 field names and defaults to the model |
| `skemadok/2.0` | `SchemaV2Reader` | Decodes the nested 2.0 format |

A reader returns a complete `SchemaDocument`. Consumers do not branch on a document version. The 1.0 reader owns the
1.0 names, such as `databaseAddress`, `role`, `extends`, `distinctValueCount` and `compositeGroups`. A new format needs
one new reader and one registry entry. It needs no dispatch change or on-disk migration chain.

A missing, null, non-textual, unknown or newer marker fails. The message names the file path, the pointer, the supplied
token and the sorted supported versions:

```
Cannot read /scratch/schema.json at /$schema: unsupported version 'skemadok/9.0'. Supported: skemadok/1.0, skemadok/2.0.
```

The format version is independent of the SkemaDok release and the Neo4j server version. The code does not compare
those numbers.

### 4.2 Convert 1.0 in memory

Opening a 1.0 file converts it in memory to the model. It does not rewrite the source, create a backup or change
`lastEditedAt`. Reads for the UI, dry runs, seeds, bulk export and generation leave the file byte for byte unchanged.

Only an explicit write touches a file:

- UI Save writes the full document to the opened file.
- `merge` writes only its output file. The output defaults to the annotated input, so a normal run replaces that file.
  A separate `-o` keeps both inputs unchanged.
- `collect` writes its output file.

Conversion keeps every stored field that the model represents: descriptions, data sources, classification, colours,
display properties, removed state, views, memberships, positions, waypoints, zoom, pan and timestamps. It does not
re-run collection or inference. A missing distinct count becomes `UNKNOWN`, a capped count becomes `LOWER_BOUND`, and
an uncapped count becomes `EXACT`, including zero. A 1.0 file does not record overlap populations, so conversion does
not invent them.

A field that the model cannot represent is an error with its pointer. The 1.0 format serialised three derived
relationship flags: `parameterized`, `isParameterized` and `displayName`. The reader ignores these flags because they
are not source data.

### 4.3 Write a file

The writer emits `skemadok/2.0` only. An attempt to emit 1.0 fails. The writer encodes first, then writes UTF-8 JSON
with a final newline to a temporary sibling file. It closes the file and replaces the target with an atomic move. For
an existing regular file, the writer keeps the supported permissions. A permission failure happens before replacement.
A target symlink resolves to its regular-file target first, so save updates the intended file and keeps the link. A
dangling or non-regular target is an error.

When atomic replacement is unavailable, the save fails and reports the failure. There is no fallback that truncates or
deletes the target first. The writer removes only the temporary file from the failed call. A failed encode, conversion,
validation or write keeps the existing bytes intact.

Atomic replacement is not a backup, a cross-process lock or a power-loss guarantee. Concurrent writers end with the
last writer's version. The writer never changes `lastEditedAt`. UI Save sets it in `SchemaService`. Collect writes null.
Merge keeps the existing document's edit time.

---

## 5. Collector design

`SchemaCollector` orchestrates the collection and owns the failure policy. It uses native Cypher only. It uses no
APOC and no Spring Data Neo4j.

Six package-private query objects hold the native Cypher queries for their procedure groups. They cover labels,
property observations, label evidence, relationships, constraints and indexes: `LabelQueries`,
`PropertyObservationQueries`, `LabelEvidenceQueries`, `RelationshipQueries`, `ConstraintQueries` and `IndexQueries`.
Each query object takes a `Session`. The query objects return raw rows or model values. `LabelQueries` returns
labels and counts. `LabelEvidenceQueries` returns a `LabelEvidenceSet`. Relationship name discovery returns strings.
The other relationship queries return raw rows.

`LabelEvidenceQueries` builds the typed evidence inside the managed-read callback. A driver retry then starts from
empty state. The query objects do not log and do not catch failures. `SchemaCollector` decodes most rows, logs
progress and applies the failure policy. The version probe stays in `SchemaCollector`. `DistinctValueCounter` keeps
its own queries.

The pure relationship group rules live in the model package. `GroupRepresentatives` selects the representative
members of a group. `RelationshipFamily` carries the base name and the member names. It also derives the grouped type
name with its trailing `_` marker.

| Data | Procedure or statement |
|---|---|
| Label inventory | `CALL db.labels()` |
| Label properties | `CALL db.schema.nodeTypeProperties()` |
| Relationship type properties | `CALL db.schema.relTypeProperties()` |
| Label counts and pairwise co-occurrence | Per-label count-store lookups plus one `MATCH (n)` scan |
| Connectivity | `CALL db.schema.visualization()` |
| Indexes | `SHOW INDEXES` |
| Constraints | `SHOW CONSTRAINTS` |

`SHOW INDEXES` and `SHOW CONSTRAINTS` need elevated privileges. On error, the collector continues with a partial schema.
The inputs to role inference do not use that leniency. A failed per-label node count or co-occurrence scan aborts the
collection. The error names the operation and label. A placeholder count would look like real evidence once it reaches
the classification. `CollectCommand` writes JSON only after collection succeeds. A failed collect writes no new
document and keeps any existing output file unchanged. A label in the token store with zero nodes is a real count, not
a failure.

The collector normalises constraint `type` strings through the `ConstraintType` enum. The enum maps server spellings
such as `UNIQUENESS` on 4.x/5.x and `NODE_PROPERTY_UNIQUENESS` since Cypher 25, plus known aliases, to one canonical
token. The stored JSON is the same on every server version. A type that the enum does not know stays as the server
reports it. The document is never silently reduced. At the end of each collect, `UnrecognisedElementsReport` checks the
document for unknown constraint and property types. It names each one in one ERROR-level block with the server version
and the upgrade remedy. Parse-time WARN lines stay as breadcrumbs. The collect still completes. The report is a notice,
not an abort.

`db.labels()` is the authoritative label source. `db.schema.nodeTypeProperties()` emits rows only for label
combinations that introduce a new property type. A TAG whose properties already exist on a co-occurring entity label
produces no row. Without the first `db.labels()` pass, the collector would omit that TAG.

### Label role detection

`LabelRoleInference` derives roles from label co-occurrence on nodes. The scan counts, per label, how many nodes carry
more labels. It counts, per label pair, how many nodes carry both labels. `LabelEvidenceQueries` groups raw label
lists first. It canonicalises each distinct list and sums identical lists before it expands unordered pairs.
`LabelCollectionBuilder` builds one mutable per-label entry while it adapts rows. `buildEvidence()` then produces an
immutable `LabelEvidenceSet`.

Each `LabelEvidence` owns that label's `LabelStatistics`, its `Properties`, the count of nodes with another label and a
`LabelOverlaps` collection. The evidence refers to the same statistics object as the final `NodeLabel`. There is no
second node total. The evidence set requires unique labels, symmetric overlaps and no self-overlap. Role inference is a
pure function in the model package and consumes the evidence set, not raw scan maps.

The evidence lives for one collection only. The collector drops it after it builds the `NodeLabel` collection. The saved
document keeps the node total and co-label names. It does not keep per-pair counts or multi-label totals. No document
stores an overlap count. Seeding works from the saved facts and classification.

#### Direction from containment

When nearly every node that carries A also carries B, and not the reverse, A is a more specific version of B. This
holds under both modelling styles. The general label can appear alone, or every concrete node can carry its full label
chain. The containment direction is the same. The threshold is 0.98 so a few drifting nodes do not break the relation.

#### Roles

A label with standalone nodes, or with no nodes at all (token-store residue), is an `ENTITY`. Standalone nodes cannot be
a tag. Labels that always appear together describe one node population. The group representative becomes the `ENTITY`.
The representative is the first property owner, then the most populous member, then the alphabetically first member.
Property-owning members become `HIERARCHY` with that label as `classification.parent`. The remaining members become
`TAG` labels on it.

A property-owning label that specialises a non-tag label becomes `HIERARCHY`. Its parent is the strongest containment.
Ties use population, then name. A property-less label that never stands alone is a `TAG`. A property-owning label with
no parent heads its family as an `ENTITY`, even when it never appears alone. This covers the label-per-type case.

Example: every `Commissioner` node carries `NamedEntity` and `Person`. Neither of those labels appears alone.
Containment makes `Commissioner` a specialisation of both. Both parents are property-less, so both are `TAG`
candidates. `Commissioner` owns the combination properties and has no valid parent left. The inference promotes it to
`ENTITY`.

#### Hosts

Every `TAG` gets its hosts: the `ENTITY` labels on the same nodes, nearest first. Tags apply to entity pools only, so
non-entity co-labels are skipped. When a tag applies only to hierarchy children, the chain root is the host. A
co-occurrence neighbourhood with no entity would be unseedable. The inference promotes its most populous label as the
group anchor. This guarantees two invariants. No `TAG` is hostless. Every `HIERARCHY` chain ends at an `ENTITY`. The
seedability check requires both.

#### Property attribution

A combination's properties belong to one label, not to every member. A property that a member already carries on its
single-label nodes stays with that member as a base property of the general label. Only properties introduced by the
combination go to its most specific member, the one with the fewest nodes. Specialisation follows the same direction.
`PropertyOwnership.assign` holds these pure rules. It consumes `LabelCount` and `PropertyObservation` values, returns
name-sorted `CollectedLabel` values, and leaves row decoding in the collector.

These rules let role inference tell a qualifier from a specialisation. A property-less marker becomes a `TAG`. A label
that introduces its own properties becomes a specialisation. Among several equally strong generalisations, the
tightest one becomes the parent, and the wider ones become its ancestors.

#### Manual override

Users can change any role in the `AnnotationPanel`. `SchemaMerger` preserves `classification` as one tuple through
re-collection and merge, because the document cannot distinguish an inferred role from a manually chosen one.

### Distinct value counts

For each scalar node property, `DistinctValueCounter` runs a capped dedupe query:

```cypher
MATCH (n:`Label`) WHERE n[$property] IS NOT NULL
WITH DISTINCT n[$property] AS v LIMIT $cap+1
RETURN count(v) AS distinctCount
```

`WITH DISTINCT ... LIMIT cap+1` dedupes while streaming and stops after `cap+1` distinct values. A result at or below
the cap is `EXACT`. A result of `cap+1` means more than `cap` values. The collector reports `LOWER_BOUND` with count
`cap`. The cap bounds query cost, not the reported exact count. Array-typed properties (any type ending `Array`) are
skipped. Array value distinctness is expensive and gives a weak cardinality signal.

A property with a single-property node UNIQUENESS or NODE KEY constraint skips the dedupe query. Uniqueness makes its
distinct count equal the number of nodes that hold the property, so a plain count is enough. A NODE KEY constraint also
guarantees that every node with the label has the property. The unfiltered label count from the count store is exact. A
UNIQUENESS constraint does not guarantee existence. Neo4j allows nodes without the constrained property. The collector
counts only nodes that hold the property through the constraint backing range index. These counts are exact by
construction. The collector reports `EXACT` even above the cap.

The collector excludes composite constraints from the per-property shortcut because only the tuple is unique. Members
continue through the capped dedupe query. The collector therefore reads constraints before the label pass.

Composite groups get their own exact count. Uniqueness prevents two nodes with all members from sharing a tuple, so
the number of such nodes is the distinct tuple count. The count sits on the defining root constraint as
`statistics.tupleDistinctCount`. It is null when distinct counting is disabled and is never capped otherwise. The
collector does not copy it onto the label. A NODE KEY group counts the whole label because every member exists. A
UNIQUENESS group counts only nodes that hold every member because Neo4j exempts nodes that miss one.

Collection is enabled by default. `CollectCommand` exposes `--no-distinct-value-counts` to disable it and
`--distinct-value-cap` (default `1000`) to change the cap. Disabled counting writes `{"kind": "UNKNOWN"}` for each
property and a null tuple count. Relationship-type properties have no count. Their types come from a `LIMIT 1000`
sample, so any count would be bounded by the sample size.

Counts belong to retained label/property pairs with the ownership from the property attribution step. A property on
several labels has one count per owning label, not one count across all nodes. An inferred `TAG` owns no properties, so
there are no per-tag conditional counts. The document stores counts only. It contains no customer value, no frequency
distribution and no null ratio. `nullable` is a boolean.

A failed distinct count propagates and aborts the collection, like a failed label count or co-occurrence scan. A
placeholder or negative count would look like real cardinality once seeding consumes it. `POINT` and `DURATION` have
no value generator and are omitted from generated nodes, so their captured count does not reproduce cardinality. The
seeder consumes the counts as [seeding.md](seeding.md) describes.

### Authentication

`CollectCommand` uses a picocli `@ArgGroup(exclusive = true)` to make the authentication modes mutually exclusive:

| Flag | Mode | Token type |
|---|---|---|
| `-u` / `-p` | Username and password | `AuthTokens.basic(username, password)` |
| `--token` | Bearer token for SSO or Aura | `AuthTokens.bearer(token)` |

`SchemaCollector.collect()` accepts a `neo4j.driver.AuthToken`, not raw credentials. The caller builds the token before
it passes it to the collector. `SchemaCollector` stays authentication-agnostic.

---

## 6. Merger design

`SchemaMerger` receives an existing annotated `SchemaDocument` and a fresh snapshot. Both inputs use the model. The
merger imports no reader and does no JSON I/O. For each entity type it does the following:

1. Build a map of existing entities keyed by `name`.
2. For a name in both inputs, take statistics, properties, pattern examples and instances from the snapshot. Take
   classification, annotations, display settings and matching property or parameter annotations from the existing
   document.
3. Keep a new name from the snapshot whole.
4. Keep an absent old name whole and set `removed: true`. Its annotations and view positions stay.
5. Take root metadata, capture time, `constraints` and `indexes` from the snapshot. Take `lastEditedAt` and every
   existing view from the existing document.
6. Return a new document. Neither input, including its views and layouts, changes on success or failure.

The merger preserves label classification as one tuple. It copies `classification.role`, `classification.parent` and
`classification.taggedEntities` together. The document cannot distinguish an inferred role from a manual one. Copying
those fields independently could pair a retained `TAG` role with hierarchy state from the new snapshot. The same rule
applies to deliberate clears. An empty description, a null parent or an empty host list supersedes the snapshot value. A
clear stays clear. New labels have no annotations to preserve and keep the roles from the snapshot. Existing labels keep
their role and classification until the user changes them.

Annotations match by entity name and then by property name on the same entity. If the snapshot drops a property with a
description or data source, the merge throws `MergeConflictException` and names every conflict. The same applies when
a relationship family loses an annotated parameter position or becomes plain. Moving the annotation to another entity
with a property of the same name, or to a different parameter slot, would guess. The result would mislead. The preflight
runs before the merger builds a result object. Both inputs and their views stay unchanged on failure.

---

## 7. Spring Boot application

`UiCommand` is a picocli `@Command` and the entry point for `ui` mode. It:

1. Registers the schema file path in `SchemaService` before the HTTP server handles requests.
2. Opens the default browser to `http://localhost:8282`.
3. Keeps the process alive until interrupted.

`SchemaService` holds only the file path and the shared `SchemaFiles` boundary. It has no in-memory document state.
Every `GET /api/schema` reads the file on disk and converts it to the model. Every `PUT /api/schema` writes the 2.0
format. The file on disk is the authoritative copy. The frontend holds the working copy in its Pinia store and writes
it on Save.

Spring Boot 4 installs Jackson 3 for framework JSON. The schema boundary uses Jackson 2. `WebMvcConfig` places a
Jackson 2 converter before the framework JSON converter. GET and PUT both use the strict current codec, not an
MVC-bound domain record.

---

## 8. REST API

`SchemaController` exposes endpoints under `/api`:

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/schema` | Read and convert the document from disk. Return current JSON |
| `PUT` | `/api/schema` | Check format validity of a current document, write it and set `lastEditedAt`. Return 204 |
| `GET` | `/api/schema/filename` | Return the schema filename as plain text |

Requests before `UiCommand` registers the schema file path return `503 Service Unavailable`. A 1.0 body on PUT returns
400 without conversion or write. An invalid file read returns 422. A filesystem read or write failure returns 500.
Error bodies carry the JSON pointer and reason, never the customer document.

The frontend client (`api/schemaApi.js`) is a thin wrapper around `fetch`. A non-2xx response throws an `Error`. A 204
response returns `null`.

Generation endpoints serve preview and download requests. `GenerateController` passes the request to `GenerateService`.
Request and response records live in `app/.../server`. Generation options and results live in `app/.../generator`.
The HTML and DOCX generators replace the `preview` template method, which covers the text formats only.

---

## 9. Frontend integration

The Vue SPA is served as static files from `app/src/main/resources/static/`. The Maven build uses
`frontend-maven-plugin` to install Node 20 and run `npm run build` during `generate-resources`. The output lands in
`static/` and is bundled into the fat JAR automatically.

In development, the Vite dev server on `:5173` proxies `/api` requests to the Spring server on `:8282`. In production,
Spring serves the SPA and the API from the same port.

See [ui-architecture.md](ui-architecture.md) for the frontend.

---

## 10. Build pipeline

```
mvn package -DskipTests
│
├── core/
│   └── compiler:compile → core classes + domain model
│
├── collector/
│   └── compiler:compile + maven-shade-plugin
│       → skemadok-collector-{version}.jar (~10 MB)
│
└── app/
    ├── frontend-maven-plugin
    │   ├── install Node 20 + npm
    │   └── npm run build → app/src/main/resources/static/
    ├── compiler:compile → Spring Boot + CLI + generators
    └── spring-boot:repackage
        → skemadok-{version}.jar (~48 MB)
```

The fat JARs are self-contained. Java 21 is the minimum for customer distribution, even when the build machine runs a
newer JDK.
