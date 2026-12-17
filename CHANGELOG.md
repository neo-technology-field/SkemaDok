# Changelog

## [0.1.0]

- first release

## [0.3.0]

- better handling of relationships with variable parts in the type name

## [0.4.0]

- editor improvements

## [0.5.0]

- no recorded changes (release notes were never filled in for this version)

## [0.6.0]

- added SSO token / bearer-token authentication for the collector
- fixed / improved several UI issues

## [0.7.0]

- collector: capture distinct-value counts (exact where constraints prove them) and composite groups, derive roles from co-occurrence, normalise Cypher 25 spellings, abort on incomplete metadata and report unrecognised types in one error block
- seeder: reproduce cardinality and composite uniqueness from the captured counts in Bolt and Parquet generation, including TAG labels
- UI and merge: improved layout and nested hierarchy boxes, routing, reveal and role editing, and manual classification, hierarchy and annotations preserved across recollection
- UI: one hierarchical layout for every view, with ELK routes, labels and self-loops, automatic relayout on membership changes, left-to-right / top-to-bottom toggle and rounded edge corners
- UI: Add All Connected node context action adds the node's relationships, neighbour labels, tags and direct hierarchy neighbours; selecting a relationship in the picker opens its annotation panel
- collector: generic relationship bases stay ungrouped by default; --group-exempt overrides the list, --group-allow removes a base from it, and --group-threshold 0 disables grouping
- metadata view: parameterised relationships show the --group-exempt <BASE> hint
