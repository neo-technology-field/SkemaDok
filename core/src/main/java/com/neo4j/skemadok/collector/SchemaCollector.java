package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.CollectedLabel;
import com.neo4j.skemadok.model.Connection;
import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.ConstraintStatistics;
import com.neo4j.skemadok.model.ConstraintType;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.EntityKind;
import com.neo4j.skemadok.model.EntityTarget;
import com.neo4j.skemadok.model.GroupRepresentatives;
import com.neo4j.skemadok.model.LabelCount;
import com.neo4j.skemadok.model.LabelEvidenceSet;
import com.neo4j.skemadok.model.LabelRoleInference;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyObservation;
import com.neo4j.skemadok.model.PropertyOwnership;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.PropertyType;
import com.neo4j.skemadok.model.RelationshipDisplay;
import com.neo4j.skemadok.model.RelationshipFamily;
import com.neo4j.skemadok.model.RelationshipStatistics;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.SchemaIndex;
import org.neo4j.driver.AuthToken;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Collects schema information from a Neo4j database through native Cypher procedures, with no APOC.
 *
 * Metadata that only enriches the document degrades with a warning: extra index and constraint
 * listings, relationship statistics and the server version. Evidence for role inference is not
 * optional. A failed label count or co-occurrence scan aborts the collection, because a placeholder
 * answer would look like real data.
 */
public class SchemaCollector {

    private static final Logger log = LoggerFactory.getLogger(SchemaCollector.class);

    private final boolean collectDistinctValueCounts;
    private final int distinctValueCap;

    /**
     * @param collectDistinctValueCounts whether to collect a capped distinct-value count per
     *                                   scalar node property (see {@link DistinctValueCounter})
     * @param distinctValueCap           cap used by the distinct-value-count query. Counts above
     *                                   this are reported as a lower bound rather than exact
     */
    public SchemaCollector(boolean collectDistinctValueCounts, int distinctValueCap) {
        this.collectDistinctValueCounts = collectDistinctValueCounts;
        this.distinctValueCap = distinctValueCap;
    }

    /**
     * Runs schema introspection against the target database.
     *
     * @param uri Bolt URI, such as bolt://localhost:7687
     * @param authToken driver token from {@link org.neo4j.driver.AuthTokens#basic} or
     *                  {@link org.neo4j.driver.AuthTokens#bearer}
     * @param database target database name
     * @param groupThreshold minimum instances to collapse parameterised type names into one group
     * @return the schema document. User annotations come later through the UI
     */
    public SchemaDocument collect(String uri, AuthToken authToken, String database, int groupThreshold) {
        return collect(uri, authToken, database, groupThreshold, RelTypeGrouper.DEFAULT_EXEMPT_BASES);
    }

    /**
     * Runs schema introspection with a custom set of grouping exemptions.
     *
     * @param groupExemptBases relationship type bases that stay ungrouped
     */
    public SchemaDocument collect(String uri, AuthToken authToken, String database, int groupThreshold,
            Set<String> groupExemptBases) {

        try (var driver = GraphDatabase.driver(uri, authToken)) {
            driver.verifyConnectivity();
            log.info("Connected to '{}'", uri);
            var config = SessionConfig.builder().withDatabase(database).build();
            try (var session = driver.session(config)) {
                return detectSchema(session, uri, database, groupThreshold, groupExemptBases);
            }
        }
    }

    SchemaDocument detectSchema(Session session, String uri, String database, int groupThreshold) {
        return detectSchema(session, uri, database, groupThreshold, RelTypeGrouper.DEFAULT_EXEMPT_BASES);
    }

    SchemaDocument detectSchema(Session session, String uri, String database, int groupThreshold,
            Set<String> groupExemptBases) {

        var capturedAt = Instant.now();
        var version = detectDatabaseVersion(session);

        // Constraints first: single-property uniqueness/key constraints let DistinctValueCounter derive exact counts without a dedupe scan, and composite constraints are the authoritative destination for tuple statistics.
        var constraints = collectConstraints(session);
        var labels = collectLabels(session, constraints);
        var relationshipTypes = collectRelationshipInformation(session, groupThreshold, groupExemptBases);

        var document = new SchemaDocument(
                capturedAt,
                null,
                new DatabaseMetadata(uri, database, version),
                labels.nodeLabels(),
                RelationshipTypes.of(relationshipTypes),
                labels.constraints(),
                collectIndexes(session),
                List.of());
        reportUnrecognisedElements(document);
        return document;
    }

    /**
     * Drift alarm for the end of a collect. Anything the type enums cannot interpret is
     * stored raw, so the document is a complete inventory of what the server said. This
     * names the uninterpretable parts in one ERROR-level block with the server version,
     * instead of leaving them as scattered parse-time WARNs. The collect always completes
     *: this is a condition report, not an abort.
     */
    private void reportUnrecognisedElements(SchemaDocument document) {
        var report = UnrecognisedElementsReport.from(document);
        if (!report.isEmpty()) {
            log.error("{}", report.summary());
        }
    }

    private LabelCollection collectLabels(Session session, Constraints constraints) {
        log.info("Collecting labels...");

        var labelQueries = new LabelQueries(session);
        var allLabelNames = labelQueries.labelNames();

        var nodeTotals = collectNodeTotals(labelQueries, allLabelNames);
        var observations = collectPropertyObservations(session);

        var labelCounts = allLabelNames.stream()
                .map(label -> new LabelCount(label, nodeTotals.get(label)))
                .toList();
        var attributed = PropertyOwnership.assign(labelCounts, observations);

        var counter = new DistinctValueCounter(collectDistinctValueCounts, distinctValueCap,
                constraints);
        var collected = attributed.stream()
                .map(label -> new CollectedLabel(
                        label.population(),
                        countProperties(session, label.population().label(), label.properties(),
                                counter)))
                .toList();

        var enrichedConstraints = attachTupleStatistics(session, constraints, counter);
        var evidence = collectLabelEvidence(session, collected);
        var nodeLabels = LabelRoleInference.infer(evidence);

        log.info("done collecting, found {} labels", nodeLabels.size());
        return new LabelCollection(nodeLabels, enrichedConstraints);
    }

    /**
     * Counts nodes with one label. A failed read aborts the collection. A placeholder such as
     * {@code -1} would look like a real count in role inference and produce an invented role.
     */
    private Map<String, Long> collectNodeTotals(LabelQueries queries, List<String> labels) {
        var totals = new LinkedHashMap<String, Long>();
        for (var label : labels) {
            totals.put(label, getLabelCount(queries, label));
        }
        return totals;
    }

    private long getLabelCount(LabelQueries queries, String label) {
        var escaped = CypherIdentifiers.escape(label);
        try {
            return queries.nodeCount(escaped);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Label count failed for '%s': %s. Collection aborted."
                            .formatted(label, reasonOf(e)), e);
        }
    }

    /**
     * Reads the property procedure once and keeps its rows as adapter input. The full label
     * combination is retained because ownership needs the combination. The domain result only
     * contains the attributed properties.
     */
    private List<PropertyObservation> collectPropertyObservations(Session session) {
        return new PropertyObservationQueries(session).observationRows().stream()
                .map(this::toRawPropertyRow)
                .map(RawPropertyRow::toObservation)
                .toList();
    }

    private RawPropertyRow toRawPropertyRow(org.neo4j.driver.Record record) {
        var typesValue = record.get("propertyTypes");
        var types = typesValue.isNull() ? List.<String>of()
                : PropertyType.legacyNamesOf(typesValue.asList(Value::asString));
        return new RawPropertyRow(
                record.get("nodeLabels").asList(Value::asString),
                record.get("propertyName").asString(""),
                types,
                record.get("mandatory").asBoolean(false));
    }

    /**
     * Enriches each attributed property with the distinct-value evidence. A constraint-protected
     * property bypasses the dedupe scan. Everything else uses the capped query.
     */
    private Properties countProperties(Session session, String label, Properties properties,
            DistinctValueCounter counter) {
        return Properties.of(properties.values().stream()
                .map(property -> counter.count(session, label, property))
                .toList());
    }

    /**
     * Attaches the exact tuple count to each authoritative composite node constraint. The
     * count is derived from the constraint's own member list. It is never stored as a second
     * per-label group.
     */
    private Constraints attachTupleStatistics(Session session, Constraints constraints,
            DistinctValueCounter counter) {
        var enriched = new ArrayList<ConstraintDefinition>();
        for (var constraint : constraints) {
            if (constraint.target().kind() == EntityKind.NODE
                    && constraint.composite()
                    && !constraint.target().names().isEmpty()) {
                var label = constraint.target().names().getFirst();
                var count = counter.countTupleHolders(session, label, constraint);
                enriched.add(new ConstraintDefinition(
                        constraint.name(),
                        constraint.type(),
                        constraint.target(),
                        constraint.properties(),
                        new ConstraintStatistics(count)));
            } else {
                enriched.add(constraint);
            }
        }
        return Constraints.of(enriched);
    }

    /**
     * Gets the failure reason for the wrapper message. {@code CollectCommand} logs only
     * {@code getMessage()}, so the cause must be in the message. The cause stays separate for callers
     * that need the stack.
     */
    private static String reasonOf(Exception e) {
        var message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    /**
     * Turns the co-occurrence scan into typed evidence: for each label, how many of its
     * nodes carry at least one further label (the diagonal, {@code a = b}). For each
     * unordered label pair, how many nodes carry both. Real co-occurrence rather than the
     * property procedure's view of it, so combinations without properties are included
     * too: {@link LabelRoleInference} needs the counts, not just the adjacency.
     *
     * <p>Package-private, like {@link #detectSchema}, so the equivalence test can compare the
     * resulting evidence with a per-node reference definition without going through role
     * inference for every intermediate value.
     */
    LabelEvidenceSet collectLabelEvidence(Session session, List<CollectedLabel> labels) {
        log.info("Collecting label co-occurrence...");
        try {
            var evidence = new LabelEvidenceQueries(session).collect(labels);
            var inCombinations = evidence.values().stream()
                    .filter(label -> !label.statistics().coLabels().isEmpty())
                    .count();
            log.info("done collecting label co-occurrence, {} label(s) appear in combinations",
                    inCombinations);
            return evidence;
        } catch (Exception e) {
            throw new IllegalStateException("""
                    Label co-occurrence scan failed: %s. Role inference would run on absent \
                    evidence, so collection aborted.""".formatted(reasonOf(e)), e);
        }
    }

    /**
     * Returns the Neo4j server version string from dbms.components().
     * Falls back to "unknown" on any error (privilege, legacy version, etc.).
     */
    private String detectDatabaseVersion(Session session) {
        try {
            var version = session.executeRead(tx -> tx.run("""
                            CALL dbms.components()
                            YIELD name, versions
                            WHERE name = 'Neo4j Kernel'
                            RETURN versions[0] AS version
                            """).single())
                    .get("version").asString("unknown");
            log.info("Neo4j version: {}", version);
            return version;
        } catch (Exception e) {
            log.warn("Unable to collect database version, using 'unknown', error: {}", e.getMessage());
            return "unknown";
        }
    }

    /**
     * Collects relationship type metadata in two phases. This avoids the slow global scan of
     * {@code db.schema.relTypeProperties()} on large schemas.
     *
     * <h3>Phase 1: name discovery</h3>
     * {@code CALL db.relationshipTypes()} reads type names from the token registry. Group detection uses
     * the name list only.
     *
     * <h3>Phase 2a: plain types</h3>
     * Each plain type gets one query for count and connectivity, and one sample for property schema.
     *
     * <h3>Phase 2b: parameterised groups</h3>
     * Each group uses a small set of representative types. These cover every variable slot with fewer
     * than ten distinct values.
     */
    private List<RelationshipType> collectRelationshipInformation(Session session,
            int groupThreshold, Set<String> groupExemptBases) {
        log.info("Collecting relationship types...");

        var queries = new RelationshipQueries(session);
        var allTypeNames = queries.typeNames();

        log.info("found {} distinct relationship types", allTypeNames.size());

        var grouper = new RelTypeGrouper(allTypeNames, groupThreshold, groupExemptBases);

        var result = new ArrayList<RelationshipType>();

        if (grouper.getGroups().isEmpty()) {
            log.info("Relationship strategy: per-type queries ({} types)", allTypeNames.size());
            result = collectPlainTypes(queries, allTypeNames);
        } else {
            result = collectDynamicTypes(queries, grouper);
        }

        result.sort(Comparator.comparing(RelationshipType::name));
        log.info("done collecting, found {} relationship type entries", result.size());
        return List.copyOf(result);
    }

    private ArrayList<RelationshipType> collectDynamicTypes(RelationshipQueries queries,
            RelTypeGrouper grouper) {

        var groups = grouper.getGroups();
        log.info("Relationship strategy: representative sampling ({} parameterised groups, {} total variants)",
                groups.size(), groups.values().stream().mapToInt(List::size).sum());
        groups.forEach((base, members) ->
                log.info("  Group: {} ({} variants)", base, members.size()));

        var result = new ArrayList<RelationshipType>();
        if (!grouper.getUngroupedNames().isEmpty()) {
            log.info("Collecting {} non-parameterised types...", grouper.getUngroupedNames().size());
            result = collectPlainTypes(queries, grouper.getUngroupedNames());
        }

        int i = 0;
        for (var entry : groups.entrySet()) {
            log.info("Collecting group {} of {}: '{}' ({} variants)",
                    ++i, groups.size(), entry.getKey(), entry.getValue().size());
            try {
                var family = new RelationshipFamily(entry.getKey(), entry.getValue());
                var grouped = collectGroupedRelType(queries, family);
                // Trailing _ marks this as a parameterised group, preventing name collision with any plain rel type that shares the same base (e.g. FOO_BASE and FOO_BASE_*)
                result.add(new RelationshipType(
                        family.groupedTypeName(),
                        grouped.statistics(),
                        grouped.properties(),
                        grouped.pattern(),
                        grouped.annotations(),
                        grouped.display(),
                        grouped.removed()));
            } catch (Exception e) {
                log.warn("Could not collect group '{}': {}", entry.getKey(), e.getMessage());
            }
        }
        return result;
    }

    /**
     * Collects individual non-parameterised types into {@code result}, logging progress every
     * 10 types so the user can see activity during a potentially long loop.
     */
    private ArrayList<RelationshipType> collectPlainTypes(RelationshipQueries queries,
            List<String> typeNames) {
        var result = new ArrayList<RelationshipType>();
        int logInterval = Math.max(1, typeNames.size() / 10);
        for (int i = 0; i < typeNames.size(); i++) {
            if (i % logInterval == 0) {
                log.info("  done {} of {}", i + 1, typeNames.size());
            }
            try {
                result.add(collectSingleRelType(queries, typeNames.get(i)));
            } catch (Exception e) {
                log.warn("Could not collect stats for relationship type {}: {}",
                        typeNames.get(i), e.getMessage());
            }
        }
        return result;
    }

    /**
     * Collects full metadata for a single non-parameterised relationship type.
     * Count and connectivity come from an exact MATCH. Property schema is sampled
     * from up to 1000 relationships using {@code valueType()} for type inference.
     *
     * <p>{@code nullable} is exact when the total count fits within the 1000-row sample.
     * otherwise it conservatively defaults to {@code true}.
     */
    private RelationshipType collectSingleRelType(RelationshipQueries queries, String typeName) {

        var escaped = CypherIdentifiers.escape(typeName);

        var rows = queries.connectionCountRows(escaped);
        var connections = buildConnectionList(rows);
        var totalCount = connections.stream().mapToLong(Connection::count).sum();

        var propRows = queries.propertyRows(escaped);

        var properties = propRows.stream()
                .filter(record -> !record.get("propKey").asString().isBlank())
                .map(record -> {
                    var propName = record.get("propKey").asString();
                    var types = PropertyType.legacyNamesOf(
                            record.get("types").asList(Value::asString));
                    var seen = record.get("seen").asLong();
                    var nullable = totalCount > 1000 || seen < totalCount;
                    return new Property(
                            propName,
                            new PropertyStatistics(types, nullable, DistinctCount.unknown()),
                            new Annotations("", ""));
                })
                .toList();

        return new RelationshipType(
                typeName,
                new RelationshipStatistics(totalCount, connections),
                Properties.of(properties),
                null,
                new Annotations("", ""),
                new RelationshipDisplay(List.of()),
                false);
    }

    /**
     * Collects schema for a parameterised group by sampling representative members.
     * Count is the number of distinct variants, not a relationship count: the total
     * relationship count for thousands of variants would require an expensive full scan.
     * Property {@code nullable} defaults to {@code true}. Sampling cannot give a reliable answer.
     */
    private RelationshipType collectGroupedRelType(RelationshipQueries queries,
            RelationshipFamily family) {

        var representatives = GroupRepresentatives.select(family.base(), family.members());
        log.info("Sampling {} representative(s) for group '{}'", representatives.size(), family.base());

        var seenConnectionKeys = new LinkedHashSet<String>();
        var mergedConnections = new ArrayList<Connection>();
        var mergedProps = new LinkedHashMap<String, Property>();

        for (var representative : representatives) {
            var escaped = CypherIdentifiers.escape(representative);
            try {
                var connRows = queries.distinctConnectionRows(escaped);
                for (var row : connRows) {
                    var startLabels = row.get("startLabels").asList(Value::asString);
                    var endLabels = row.get("endLabels").asList(Value::asString);
                    var key = startLabels + "->" + endLabels;
                    if (seenConnectionKeys.add(key)) {
                        mergedConnections.add(new Connection(startLabels, endLabels, 0L));
                    }
                }

                var propRows = queries.distinctPropertyRows(escaped);
                for (var row : propRows) {
                    var propName = row.get("propKey").asString();
                    if (propName.isBlank()) {
                        continue;
                    }
                    var types = PropertyType.legacyNamesOf(row.get("types").asList(Value::asString));
                    mergedProps.merge(propName,
                            new Property(propName,
                                    new PropertyStatistics(types, true, DistinctCount.unknown()),
                                    new Annotations("", "")),
                            (existing, incoming) -> {
                                var merged = new ArrayList<>(existing.statistics().types());
                                merged.addAll(incoming.statistics().types());
                                return new Property(propName,
                                        new PropertyStatistics(
                                                merged.stream().distinct().sorted().toList(),
                                                true,
                                                DistinctCount.unknown()),
                                        existing.annotations());
                            });
                }
            } catch (Exception e) {
                log.warn("Could not sample representative '{}' for group '{}': {}",
                        representative, family.base(), e.getMessage());
            }
        }

        var sortedConnections = mergedConnections.stream()
                .sorted(Comparator.comparing((Connection connection) ->
                                connection.startLabels().toString())
                        .thenComparing(connection -> connection.endLabels().toString()))
                .toList();

        return RelTypeGrouper.buildGrouped(
                family.base(), family.members(), List.copyOf(mergedProps.values()),
                family.members().size(), sortedConnections);
    }

    /**
     * Converts query rows into a sorted list of {@link Connection} entries.
     *
     * Each row has the full start and end label sets plus a count. Rows with the same normalised label
     * pair merge by adding counts. The full-scan query can group differently from the per-type query.
     */
    private List<Connection> buildConnectionList(List<org.neo4j.driver.Record> rows) {
        // Use a zero-count sentinel as map key so equal label-set pairs collapse regardless of count.
        var countsByPattern = new LinkedHashMap<Connection, Long>();
        for (var row : rows) {
            var startLabels = row.get("startLabels").asList(Value::asString);
            var endLabels = row.get("endLabels").asList(Value::asString);
            var rowCount = row.get("cnt").asLong();
            var key = new Connection(startLabels, endLabels, 0L);
            countsByPattern.merge(key, rowCount, Long::sum);
        }
        return countsByPattern.entrySet().stream()
                .map(entry -> new Connection(
                        entry.getKey().startLabels(),
                        entry.getKey().endLabels(),
                        entry.getValue()))
                .sorted(Comparator.comparing((Connection connection) ->
                                connection.startLabels().toString())
                        .thenComparing(connection -> connection.endLabels().toString()))
                .toList();
    }

    private List<SchemaIndex> collectIndexes(Session session) {
        log.info("Collecting indexes...");
        try {
            var indexes = new IndexQueries(session).indexRows().stream()
                    .map(record -> {
                        var kind = entityKindOf(record.get("entityType").asString());
                        if (kind == null) {
                            log.warn("Skipping index '{}' with unknown entity type",
                                    record.get("name").asString());
                            return null;
                        }
                        return new SchemaIndex(
                                record.get("name").asString(),
                                record.get("type").asString(),
                                new EntityTarget(kind,
                                        asStringList(record.get("labelsOrTypes"))),
                                asStringList(record.get("properties")),
                                record.get("state").asString(),
                                record.get("readCount").asLong(0),
                                formatIndexConfig(record.get("options")));
                    })
                    .filter(Objects::nonNull)
                    .toList();
            log.info("done collecting, found {} indexes", indexes.size());
            return indexes;
        } catch (Exception e) {
            log.warn("Could not collect indexes: {}", e.getMessage());
            return List.of();
        }
    }

    private Constraints collectConstraints(Session session) {
        log.info("Collecting constraints...");
        try {
            var constraints = new ConstraintQueries(session).constraintRows().stream()
                    .map(record -> {
                        var kind = entityKindOf(record.get("entityType").asString());
                        if (kind == null) {
                            log.warn("Skipping constraint '{}' with unknown entity type",
                                    record.get("name").asString());
                            return null;
                        }
                        return new ConstraintDefinition(
                                record.get("name").asString(),
                                ConstraintType.normalise(record.get("type").asString()),
                                new EntityTarget(kind,
                                        asStringList(record.get("labelsOrTypes"))),
                                asStringList(record.get("properties")),
                                new ConstraintStatistics(null));
                    })
                    .filter(Objects::nonNull)
                    .toList();
            log.info("done collecting, found {} constraints", constraints.size());
            return Constraints.of(constraints);
        } catch (Exception e) {
            log.warn("Could not collect constraints: {}", e.getMessage());
            return Constraints.empty();
        }
    }

    private static EntityKind entityKindOf(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "node" -> EntityKind.NODE;
            case "relationship" -> EntityKind.RELATIONSHIP;
            default -> null;
        };
    }

    /**
     * Converts a driver {@link Value} to a string list in server order. A null value gives an empty
     * list. SHOW INDEXES returns null for {@code labelsOrTypes} and {@code properties} on LOOKUP
     * indexes.
     *
     * Order is metadata here. Composite constraint and index member order can alter semantics, so the
     * list keeps the reported order. Co-labels and connection endpoints use their own sort rules.
     */
    private List<String> asStringList(Value value) {
        if (value.isNull()) {
            return List.of();
        }
        return value.asList(Value::asString);
    }

    /**
     * Extracts the {@code indexConfig} inner map from the {@code options} column and formats it
     * as a sorted {@code key=value} string. Returns an empty string for RANGE indexes (empty config)
     * and for LOOKUP indexes (null options).
     */
    private String formatIndexConfig(Value options) {
        if (options.isNull()) {
            return "";
        }
        var config = options.get("indexConfig");
        if (config.isNull()) {
            return "";
        }
        return config.asMap().entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .sorted()
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * The collected label set together with the constraint collection that received the
     * composite tuple statistics. The two are produced by different reads but must be
     * written as one document, so they travel together rather than through mutable fields.
     */
    private record LabelCollection(NodeLabels nodeLabels, Constraints constraints) {
    }

    /**
     * One raw row from db.schema.nodeTypeProperties(): the full label combination plus the
     * property evidence, before ownership is resolved.
     */
    private record RawPropertyRow(List<String> nodeLabels, String propertyName,
                                  List<String> types, boolean mandatory) {

        private PropertyObservation toObservation() {
            return new PropertyObservation(nodeLabels, propertyName, types, mandatory);
        }
    }
}
