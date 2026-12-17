package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.*;
import com.neo4j.skemadok.model.Properties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for SchemaCollector against a real Neo4j instance.
 *
 * The tests cover deduplication, nullable inference, tag labels, role inference, distinct-value
 * counts, quoted identifiers and the co-occurrence scan. They use Testcontainers.
 */
@Testcontainers
class SchemaCollectorIT {

    private static final String ADMIN_PASSWORD = "test-password";

    @Container
    static final Neo4jContainer<?> neo4j = new Neo4jContainer<>("neo4j:latest")
            .withAdminPassword(ADMIN_PASSWORD);

    @BeforeAll
    static void loadTestData() {
        try (Driver driver = GraphDatabase.driver(neo4j.getBoltUrl(),
                AuthTokens.basic("neo4j", ADMIN_PASSWORD));
             Session session = driver.session()) {

            // Core entities Pure single-label Person nodes to keep the schema clean for connectivity tests.
            session.run("CREATE (:Person {name: 'Alice', age: 30})");
            session.run("CREATE (:Person {name: 'Bob',   age: 45})");
            session.run("CREATE (:Person {name: 'Carol', age: 50})");
            session.run("CREATE (:Organization {name: 'Neo4j'})");
            session.run("CREATE (:Company      {name: 'Acme', revenue: 5000000})");

            // Multi-label Person nodes — name/age stay with Person (owned via its single-label nodes); Employee and Manager introduce their own id property on the combination, which is attributed to them as the most specific members. That property ownership is what makes them specialise Person rather than tag it.
            session.run("CREATE (:Person:Employee {name: 'Dave', age: 28, employeeId: 'E1'})");
            session.run("CREATE (:Person:Manager  {name: 'Eve',  age: 42, managerCode: 'M1'})");

            // Connectivity: two endpoint patterns for WORKS_FOR Alice → Organization and Bob → Company create two distinct schema patterns for WORKS_FOR. Without deduplication, Person would appear twice in startLabels.
            session.run("MATCH (p:Person {name:'Alice'}), (o:Organization) CREATE (p)-[:WORKS_FOR]->(o)");
            session.run("MATCH (p:Person {name:'Bob'}),  (c:Company)      CREATE (p)-[:WORKS_FOR]->(c)");

            // Boolean / TAG labels Tags are created directly with multi-label CREATE so they never appear alone. One pure Article node (Template) ensures Article itself is NOT auto-tagged.
            session.run("CREATE (:Article:Featured  {title: 'Advanced Neo4j',   views: 250})");
            session.run("CREATE (:Article:Draft      {title: 'Work in progress', views:   0})");
            session.run("CREATE (:Article:Published  {title: 'Intro to Graphs',  views: 100})");
            session.run("CREATE (:Article            {title: 'Template',         views:  50})");

            // RBAC role labels accountId/email are owned by Account through its single-label nodes, so the combination rows keep them there and the role labels introduce nothing — they stay property-free. One pure Account node (A4) keeps Account from being specialised-only.
            session.run("CREATE (:Account:Admin  {accountId: 'A1', email: 'admin@neo4j.com'})");
            session.run("CREATE (:Account:Editor {accountId: 'A2', email: 'ed@neo4j.com'})");
            session.run("CREATE (:Account:Viewer {accountId: 'A3', email: 'guest@neo4j.com'})");
            session.run("CREATE (:Account        {accountId: 'A4', email: 'svc@neo4j.com'})");

            // Nullable / deduplication scenario 'name' and 'price' appear in both single-label and multi-label rows, always mandatory, and stay with Widget (owned via its single-label nodes). 'discount' only exists on the combination, so it is attributed to XSpecial — the least populous member — and is nullable: it has no single-label row, only a multi-label row with mandatory=false, and is absent on one XSpecial node.
            session.run("CREATE (:Widget           {name: 'Basic',   price:  9.99})");
            session.run("CREATE (:Widget:XSpecial  {name: 'Premium', price: 19.99, discount: 0.10})");
            session.run("CREATE (:Widget:XSpecial  {name: 'Deluxe',  price: 29.99})");
            // A third XSpecial keeps the child population distinct from Widget's and gives discount two held values, so coverage assertions can tell which population the count came from.
            session.run("CREATE (:Widget:XSpecial  {name: 'Ultra',   price: 39.99, discount: 0.20})");
            // A sibling specialisation outside XSpecial. A distinct count across the whole Widget population (3) differs from XSpecial own count (2). A count across the parent population would expose the difference.
            session.run("CREATE (:Widget:XClearance {name: 'Clearance', price: 4.99, discount: 0.30})");

            // Hierarchy: Category tree Single-label nodes with multiple properties and SUBCATEGORY_OF relationships. The collector does not yet detect hierarchy — these remain unclassified (ENTITY) in v1.
            session.run("CREATE (:Category {name: 'Electronics', level: 1})");
            session.run("CREATE (:Category {name: 'Phones',      level: 2, parent: 'Electronics'})");
            session.run("CREATE (:Category {name: 'Laptops',     level: 2, parent: 'Electronics'})");
            session.run("""
                    MATCH (p:Category {level:1}), (c:Category)
                    WHERE c.parent = p.name
                    CREATE (c)-[:SUBCATEGORY_OF]->(p)
                    """);

            // Property-free label: appears alone with no properties CREATE (:Pending) yields nodeLabels=['Pending'], propertyName=null in db.schema.nodeTypeProperties() — the case the collector must not drop.
            session.run("CREATE (:Pending)");

            // Property-free multi-label TAG: PendingFlag appears only with another label. The combination has no properties, and Neo4j can omit the combination row from db.schema.nodeTypeProperties(). db.labels() guarantees discovery.
            session.run("MATCH (n:Pending) SET n:PendingFlag");

            // Co-occurrence equivalence fixtures A property-less combination repeated across three nodes. Both labels always appear together, so they are mutually contained: containment is 1.0 in both directions and the combination's population is three, not one.
            session.run("CREATE (:SilentA:SilentB)");
            session.run("CREATE (:SilentA:SilentB)");
            session.run("CREATE (:SilentA:SilentB)");

            // A three-label property-less combination. Its pair counts, and its diagonal totals for nodes with other labels, must match the direct per-node definition rather than being derived from any one pair.
            session.run("CREATE (:TripleA:TripleB:TripleC)");
            session.run("CREATE (:TripleA:TripleB:TripleC)");

            // Constraint (causes extra rows in nodeTypeProperties)
            session.run("CREATE CONSTRAINT person_name_unique FOR (p:Person) REQUIRE p.name IS UNIQUE");

            // Distinct-value-count testing Three distinct 'kind' values (one repeated) on single-label nodes → exact count. 'tags' (StringArray) appears on only one node and must be excluded from counting.
            session.run("CREATE (:MetricEvent {kind: 'CPU'})");
            session.run("CREATE (:MetricEvent {kind: 'Memory'})");
            session.run("CREATE (:MetricEvent {kind: 'CPU'})");
            session.run("CREATE (:MetricEvent {kind: 'Disk', tags: ['ssd', 'nvme']})");

            // Five distinct 'code' values — used with a cap of 3 to exercise the capped path.
            for (int i = 1; i <= 5; i++) {
                session.run("CREATE (:HighCardinality {code: 'C" + i + "'})");
            }

            // Identifier quoting: a label with a space and a backtick The node count and the distinct-value query both interpolate the label, so both must quote it and double the internal backtick. Unquoted, the count match fails and the label's population is unknown.
            session.run("CREATE (:`Odd Label``Name` {kind: 'A'})");
            session.run("CREATE (:`Odd Label``Name` {kind: 'B'})");
            session.run("CREATE (:`Odd Label``Name` {kind: 'A'})");

            // Parameterized relationship types (ParameterisedGroups tests) 12 PROMOTED_N variants between Buyer and Listing trigger the per-group scan path (collect() uses threshold=2, so 12 variants ≥ 2 → group detected).
            session.run("CREATE (:Buyer {id: 'B1'})");
            session.run("CREATE (:Listing {id: 'L1', src: 'SRC1', ext: '1'})");
            for (int i = 1; i <= 12; i++) {
                session.run("MATCH (b:Buyer), (l:Listing) CREATE (b)-[:" + "PROMOTED_" + i + "]->(l)");
            }

            // Uniqueness-constraint shortcut for distinct counting Three further listings with distinct src values, created after the PROMOTED loop so they stay relationship-free and the parameterised-group counts hold.
            session.run("CREATE (:Listing {id: 'L2', src: 'SRC2', ext: '2'})");
            session.run("CREATE (:Listing {id: 'L3', src: 'SRC3', ext: '3'})");
            session.run("CREATE (:Listing {id: 'L4', src: 'SRC4', ext: '4'})");
            // Sku.sku: single-property UNIQUENESS constraint with one node missing the property — proves the exact count is the number of property holders (3), not the node count (4).
            session.run("CREATE (:Sku {sku: 'S1'})");
            session.run("CREATE (:Sku {sku: 'S2'})");
            session.run("CREATE (:Sku {sku: 'S3'})");
            session.run("CREATE (:Sku {name: 'no-sku'})");
            session.run("CREATE CONSTRAINT sku_unique FOR (s:Sku) REQUIRE s.sku IS UNIQUE");

            // Listing(src, ext): composite uniqueness — only the tuple is unique, so src must still go through the capped dedupe (4 distinct srcs).
            session.run("CREATE CONSTRAINT listing_ref FOR (l:Listing) REQUIRE (l.src, l.ext) IS UNIQUE");
        }
    }

    // Deduplication

    private SchemaDocument collect() {
        // Threshold=2 keeps the test data unaffected while still exercising the grouping path.
        return new SchemaCollector(true, 1000).collect(neo4j.getBoltUrl(),
                AuthTokens.basic("neo4j", ADMIN_PASSWORD), "neo4j", 2);
    }

    // Nullable properties

    private SchemaDocument collectWithDistinctValueCap(int cap) {
        return new SchemaCollector(true, cap).collect(neo4j.getBoltUrl(),
                AuthTokens.basic("neo4j", ADMIN_PASSWORD), "neo4j", 2);
    }

    // Role detection

    private NodeLabel findLabel(SchemaDocument doc, String name) {
        return doc.nodeLabels().find(name)
                .orElseThrow(() -> new AssertionError("Label '%s' not found".formatted(name)));
    }

    // taggedEntities inference

    private Property findProperty(NodeLabel label, String name) {
        return label.properties().find(name)
                .orElseThrow(() -> new AssertionError(
                        "Property '%s' not found on label '%s'".formatted(name, label.name())));
    }

    // Label discovery via db.labels()

    private RelationshipType findRel(SchemaDocument doc, String name) {
        return doc.relationshipTypes().find(name)
                .orElseThrow(() -> new AssertionError("Relationship type '%s' not found".formatted(name)));
    }

    // Distinct value counts

    private void assertSorted(java.util.List<String> list, String message) {
        var copy = new ArrayList<>(list);
        Collections.sort(copy);
        assertEquals(copy, list, message);
    }

    // Infrastructure

    @Nested
    class Deduplication {

        @Test
        void labelPropertiesContainNoDuplicates() {
            var doc = collect();
            for (var label : doc.nodeLabels().values()) {
                var names = label.properties().values().stream().map(Property::name).toList();
                assertEquals(new HashSet<>(names).size(), names.size(),
                        "Label '%s' has duplicate properties: %s".formatted(label.name(), names));
            }
        }

        @Test
        void personNameAppearsExactlyOnce() {
            // Pure :Person nodes exist alongside :Person:Employee and :Person:Manager. Without deduplication, 'name' would appear multiple times for Person.
            var person = findLabel(collect(), "Person");
            var count = person.properties().values().stream()
                    .filter(p -> "name".equals(p.name())).count();
            assertEquals(1, count, "Property 'name' should appear exactly once for Person");
        }

        @Test
        void connectionLabelListsContainNoDuplicatesWithinEachPair() {
            for (var rel : collect().relationshipTypes().values()) {
                for (var conn : rel.statistics().connections()) {
                    var starts = conn.startLabels();
                    assertEquals(new HashSet<>(starts).size(), starts.size(),
                            "Rel '%s' has duplicate startLabels in connection: %s".formatted(rel.name(), starts));
                    var ends = conn.endLabels();
                    assertEquals(new HashSet<>(ends).size(), ends.size(),
                            "Rel '%s' has duplicate endLabels in connection: %s".formatted(rel.name(), ends));
                }
            }
        }

        @Test
        void connectionLabelListsAreSortedAlphabetically() {
            for (var rel : collect().relationshipTypes().values()) {
                for (var conn : rel.statistics().connections()) {
                    assertSorted(conn.startLabels(),
                            "startLabels in connection for '%s' not sorted".formatted(rel.name()));
                    assertSorted(conn.endLabels(),
                            "endLabels in connection for '%s' not sorted".formatted(rel.name()));
                }
            }
        }

        @Test
        void worksForConnectsPersonToBothOrganizationAndCompany() {
            var worksFor = findRel(collect(), "WORKS_FOR");
            var connections = worksFor.statistics().connections();
            assertTrue(connections.stream().anyMatch(conn ->
                    conn.startLabels().equals(List.of("Person")) &&
                            conn.endLabels().equals(List.of("Company")) &&
                            conn.count() > 0));
            assertTrue(connections.stream().anyMatch(conn ->
                    conn.startLabels().equals(List.of("Person")) &&
                            conn.endLabels().equals(List.of("Organization")) &&
                            conn.count() > 0));
        }
    }

    // Property-free labels

    @Nested
    class NullableProperties {

        @Test
        void propertyMandatoryInSingleLabelContextIsNotNullable() {
            // Widget appears alone (pure :Widget node) with name and price always present. The single-label row says mandatory=true → nullable=false.
            var widget = findLabel(collect(), "Widget");
            assertFalse(findProperty(widget, "name").statistics().nullable(),
                    "Widget.name is on all Widget nodes (single-label mandatory=true) — must not be nullable");
            assertFalse(findProperty(widget, "price").statistics().nullable(),
                    "Widget.price is on all Widget nodes — must not be nullable");
        }

        @Test
        void propertyOnlyInMultiLabelContextIsNullable() {
            // discount exists only on the [Widget,XSpecial] combination and is absent on one of those nodes → mandatory=false. No single-label row exists for it, so the collector cannot confirm it is required → must be nullable. Attribution puts it on XSpecial, the least populous member of the combination.
            var xSpecial = findLabel(collect(), "XSpecial");
            assertTrue(findProperty(xSpecial, "discount").statistics().nullable(),
                    "XSpecial.discount is absent on some Widget+XSpecial nodes — must be nullable");
        }

        @Test
        void personNameIsNotNullable() {
            // Pure :Person nodes always have 'name' → single-label mandatory=true.
            var person = findLabel(collect(), "Person");
            assertFalse(findProperty(person, "name").statistics().nullable(),
                    "Person.name is on all single-label Person nodes — must not be nullable");
        }
    }

    // Parameterised groups

    @Nested
    class RoleDetection {

        @Test
        void labelsNeverAppearsAloneAreAutoTagged() {
            var doc = collect();
            for (var name : List.of("Draft", "Featured", "Published",
                    "Admin", "Editor", "Viewer")) {
                assertEquals(LabelRole.TAG, findLabel(doc, name).classification().role(),
                        "'%s' never appears alone — should be auto-detected as TAG".formatted(name));
            }
        }

        @Test
        void labelsAppearsAloneAreNotAutoTagged() {
            var doc = collect();
            for (var name : List.of("Article", "Account", "Person", "Widget", "Category")) {
                assertNotEquals(LabelRole.TAG, findLabel(doc, name).classification().role(),
                        "'%s' appears alone — must NOT be auto-detected as TAG".formatted(name));
            }
        }

        @Test
        void propertyFreeLabelAppearsAloneIsNotAutoTagged() {
            // :Pending appears alone with no properties — must not be classified as TAG.
            assertNotEquals(LabelRole.TAG, findLabel(collect(), "Pending").classification().role());
        }

        @Test
        void specialisationWithOwnPropertiesIsHierarchy() {
            // :Person:Employee and :Person:Manager — every Employee/Manager node also carries Person, and each introduces its own id property on the combination, so they extend Person rather than tag it. XSpecial introduces 'discount' on the Widget combination and extends Widget the same way.
            var doc = collect();
            var employee = findLabel(doc, "Employee");
            assertEquals(LabelRole.HIERARCHY, employee.classification().role());
            assertEquals("Person", employee.classification().parent());
            var manager = findLabel(doc, "Manager");
            assertEquals(LabelRole.HIERARCHY, manager.classification().role());
            assertEquals("Person", manager.classification().parent());
            var xSpecial = findLabel(doc, "XSpecial");
            assertEquals(LabelRole.HIERARCHY, xSpecial.classification().role());
            assertEquals("Widget", xSpecial.classification().parent());
        }
    }


    @Nested
    class TaggedEntitiesInference {

        @Test
        void tagWithSingleEntityCoLabelGetsTaggedEntitiesPopulated() {
            // Featured, Draft, Published each co-occur only with Article (ENTITY). The collector should auto-fill taggedEntities rather than leaving it for manual annotation.
            var doc = collect();
            for (var name : List.of("Featured", "Draft", "Published")) {
                var tag = findLabel(doc, name);
                assertEquals(List.of("Article"), tag.classification().taggedEntities(),
                        "'%s' has exactly one ENTITY co-label — taggedEntities should be auto-filled".formatted(name));
            }
        }

        @Test
        void taggedEntitiesRespectRoleBoundary() {
            // Admin, Editor, Viewer co-occur only with Account (ENTITY) → auto-filled.
            var doc = collect();
            for (var entry : Map.of(
                    "Admin", "Account",
                    "Editor", "Account",
                    "Viewer", "Account"
            ).entrySet()) {
                var tag = findLabel(doc, entry.getKey());
                assertEquals(List.of(entry.getValue()), tag.classification().taggedEntities(),
                        "'%s' should have taggedEntities=[%s]".formatted(entry.getKey(), entry.getValue()));
            }
        }
    }

    @Nested
    class LabelDiscovery {

        @Test
        void propertyFreeMultiLabelTagIsDiscovered() {
            // PendingFlag applies only to property-free :Pending nodes. The combination has no properties, and Neo4j can omit its row from db.schema.nodeTypeProperties(). db.labels() guarantees discovery. Both labels always appear on one node, so inference groups them: Pending holds the pair, PendingFlag qualifies it.
            var label = findLabel(collect(), "PendingFlag");
            assertTrue(label.properties().isEmpty());
            assertEquals(LabelRole.TAG, label.classification().role());
            assertEquals(List.of("Pending"), label.classification().taggedEntities());
        }

        @Test
        void allKnownLabelsArePresent() {
            var collected = collect().nodeLabels().values().stream()
                    .map(NodeLabel::name)
                    .collect(java.util.stream.Collectors.toSet());
            for (var expected : List.of(
                    "Person", "Organization", "Company", "Employee", "Manager",
                    "Article", "Featured", "Draft", "Published",
                    "Account", "Admin", "Editor", "Viewer",
                    "Widget", "XSpecial",
                    "Category", "Pending", "PendingFlag",
                    "SilentA", "SilentB", "TripleA", "TripleB", "TripleC",
                    "Buyer", "Listing", "Sku")) {
                assertTrue(collected.contains(expected),
                        "Label '%s' missing from collected schema".formatted(expected));
            }
        }
    }

    @Nested
    class CoOccurrenceEquivalence {

        /**
         * The reference definition: every multi-label node is expanded into its unordered
         * label pairs and counted directly. Deliberately ungrouped and unsorted so it is
         * independent of the collector's pre-aggregation and canonical ordering.
         */
        private static final String DIRECT_PAIR_QUERY = """
                MATCH (n)
                WHERE size(labels(n)) > 1
                UNWIND labels(n) AS a
                UNWIND labels(n) AS b
                WITH n, a, b
                WHERE a <= b
                RETURN a, b, count(DISTINCT n) AS cnt
                ORDER BY a, b
                """;

        @Test
        void scanCountsMatchThePerNodeDefinition() {
            var expected = directEvidence(Map.of());
            var actual = withSession(session -> new SchemaCollector(true, 1000)
                    .collectLabelEvidence(session, collectedLabels(session)));

            assertEquals(expected.values().stream().map(LabelEvidence::label).toList(),
                    actual.values().stream().map(LabelEvidence::label).toList(),
                    "Every label must be present in both evidence models");
            for (var expectedLabel : expected.values()) {
                var label = expectedLabel.label();
                var actualLabel = actual.get(label);
                assertEquals(expectedLabel.statistics().nodeCount(),
                        actualLabel.statistics().nodeCount(),
                        "Node count must match for " + label);
                assertEquals(expectedLabel.nodesWithOtherLabels(),
                        actualLabel.nodesWithOtherLabels(),
                        "Nodes with other labels must match for " + label);
                assertEquals(expectedLabel.statistics().coLabels(),
                        actualLabel.statistics().coLabels(),
                        "Co-labels must match for " + label);
                for (var other : expectedLabel.statistics().coLabels()) {
                    assertEquals(expectedLabel.overlaps().countWith(other),
                            actualLabel.overlaps().countWith(other),
                            "Overlap must match for " + label + " and " + other);
                }
            }
        }

        @Test
        void inferredRolesMatchThePerNodeDefinition() {
            // Role inference is deterministic given its evidence, so feeding it the direct per-node counts must reproduce every classification the collector derived from its grouped scan.
            var doc = collect();
            var properties = new HashMap<String, Properties>();
            doc.nodeLabels().values().forEach(label ->
                    properties.put(label.name(), label.properties()));
            var expected = LabelRoleInference.infer(directEvidence(properties));

            for (var label : doc.nodeLabels().values()) {
                var classification = expected.get(label.name()).classification();
                assertEquals(classification.role(), label.classification().role(),
                        "Role for '%s' must match the per-node definition".formatted(label.name()));
                assertEquals(classification.parent(), label.classification().parent(),
                        "Hierarchy parent for '%s' must match the per-node definition"
                                .formatted(label.name()));
                assertEquals(classification.taggedEntities(),
                        label.classification().taggedEntities(),
                        "Tagged entities for '%s' must match the per-node definition"
                                .formatted(label.name()));
            }
        }

        @Test
        void repeatedPropertylessAndThreeLabelCombinationsAreCountedOncePerNode() {
            var scan = withSession(session -> new SchemaCollector(true, 1000)
                    .collectLabelEvidence(session, collectedLabels(session)));

            // SilentA:SilentB repeats across three nodes, property-less. Its diagonal and pair totals are the repeated combination's population, not a row count.
            assertEquals(3L, scan.get("SilentA").nodesWithOtherLabels());
            assertEquals(3L, scan.get("SilentB").nodesWithOtherLabels());
            assertEquals(3L, scan.get("SilentA").overlaps().countWith("SilentB"));
            assertEquals(3L, scan.get("SilentB").overlaps().countWith("SilentA"));

            // TripleA:TripleB:TripleC has two nodes. Every diagonal and pair count is two, so the expansion must not count a pair twice.
            for (var label : List.of("TripleA", "TripleB", "TripleC")) {
                assertEquals(2L, scan.get(label).nodesWithOtherLabels());
                for (var other : List.of("TripleA", "TripleB", "TripleC")) {
                    if (!label.equals(other)) {
                        assertEquals(2L, scan.get(label).overlaps().countWith(other),
                                "%s and %s must be counted once per node".formatted(label, other));
                    }
                }
            }

            // Standalone labels never enter the scan: Category only ever appears alone.
            assertEquals(0L, scan.get("Category").nodesWithOtherLabels());
            assertTrue(scan.get("Category").statistics().coLabels().isEmpty());
        }

        /**
         * Evidence assembled from the deliberately ungrouped per-node reference query. The
         * properties map supplies only the property-ownership signal role inference reads.
         * counts always come from this query, never from the collector.
         */
        private LabelEvidenceSet directEvidence(Map<String, Properties> properties) {
            return withSession(session -> {
                var totals = nodeTotals(session);
                var builder = new LabelCollectionBuilder();
                totals.forEach((label, count) -> builder.registerLabel(label, count,
                        properties.getOrDefault(label, Properties.empty())));
                session.executeRead(tx -> {
                    tx.run(DIRECT_PAIR_QUERY).stream().forEach(record -> {
                        var first = record.get("a").asString();
                        var second = record.get("b").asString();
                        var count = record.get("cnt").asLong();
                        if (first.equals(second)) {
                            builder.addMultiLabelNodes(first, count);
                        } else {
                            builder.addOverlap(first, second, count);
                        }
                    });
                    return null;
                });
                return builder.buildEvidence();
            });
        }

        private static List<CollectedLabel> collectedLabels(Session session) {
            return nodeTotals(session).entrySet().stream()
                    .map(entry -> new CollectedLabel(
                            new LabelCount(entry.getKey(), entry.getValue()),
                            Properties.empty()))
                    .toList();
        }

        private static Map<String, Long> nodeTotals(Session session) {
            var labels = session.run("CALL db.labels() YIELD label RETURN label")
                    .list(record -> record.get("label").asString());
            var totals = new HashMap<String, Long>();
            for (var label : labels) {
                totals.put(label, session.run("""
                                MATCH (n:`%s`) RETURN count(n) AS cnt
                                """.formatted(CypherIdentifiers.escape(label)))
                        .single().get("cnt").asLong());
            }
            return totals;
        }

        private <T> T withSession(java.util.function.Function<Session, T> work) {
            try (Driver driver = GraphDatabase.driver(neo4j.getBoltUrl(),
                    AuthTokens.basic("neo4j", ADMIN_PASSWORD));
                 Session session = driver.session()) {
                return work.apply(session);
            }
        }
    }

    @Nested
    class DistinctValueCounts {

        @Test
        void distinctCountUnderCapIsExact() {
            // CPU, Memory, Disk = 3 distinct 'kind' values (one CPU repeated).
            var metricEvent = findLabel(collect(), "MetricEvent");
            var kind = findProperty(metricEvent, "kind");
            assertEquals(DistinctCount.exact(3), kind.statistics().distinctCount());
        }

        @Test
        void arrayTypedPropertyIsExcludedFromDistinctCounting() {
            var metricEvent = findLabel(collect(), "MetricEvent");
            var tags = findProperty(metricEvent, "tags");
            assertEquals(DistinctCount.unknown(), tags.statistics().distinctCount(),
                    "Array-typed property 'tags' must be excluded from distinct-value counting");
        }

        @Test
        void distinctCountOverCapIsReportedAsALowerBoundAtTheCapValue() {
            // 5 distinct 'code' values with a cap of 3 must report a lower bound of 3.
            var highCardinality = findLabel(collectWithDistinctValueCap(3), "HighCardinality");
            var code = findProperty(highCardinality, "code");
            assertEquals(DistinctCount.lowerBound(3), code.statistics().distinctCount());
        }

        @Test
        void uniquenessConstrainedPropertyReportsExactHolderCountAboveTheCap() {
            // 3 of the 4 Sku nodes hold 'sku' — uniqueness does not require existence, so the exact count is the holder count, not the node count. Cap 2 makes this also prove the cap bypass: 3 > 2 yet reported exactly.
            var sku = findLabel(collectWithDistinctValueCap(2), "Sku");
            assertEquals(4L, sku.statistics().nodeCount());
            var skuProp = findProperty(sku, "sku");
            assertEquals(DistinctCount.exact(3), skuProp.statistics().distinctCount());
        }

        @Test
        void uniquenessConstrainedPersonNameBypassesTheCap() {
            // Person.name is uniqueness-constrained and held by all 5 Person nodes; with cap 3 the exact count 5 must still be reported.
            var person = findLabel(collectWithDistinctValueCap(3), "Person");
            var name = findProperty(person, "name");
            assertEquals(DistinctCount.exact(5), name.statistics().distinctCount());
        }

        @Test
        void compositeUniquenessStillGoesThroughTheCappedDedupe() {
            // Only the (src, ext) tuple is unique — src itself has 4 distinct values, so with cap 3 the dedupe path must report a lower bound, not an exact count.
            var listing = findLabel(collectWithDistinctValueCap(3), "Listing");
            var src = findProperty(listing, "src");
            assertEquals(DistinctCount.lowerBound(3), src.statistics().distinctCount());
        }

        @Test
        void compositeConstraintRecordsExactTupleCountAboveTheCap() {
            // All 4 listings hold both members → 4 distinct (src, ext) tuples. The tuple count is exact by construction and bypasses the cap, unlike the members.
            var constraints = collectWithDistinctValueCap(3).constraints();
            var composite = compositeConstraints(constraints, "Listing");
            assertEquals(1, composite.size());
            var constraint = composite.getFirst();
            assertEquals(List.of("src", "ext"), constraint.properties());
            assertEquals(4L, constraint.statistics().tupleDistinctCount());
        }

        @Test
        void singlePropertyConstraintIsNotComposite() {
            var constraints = collect().constraints();
            assertTrue(constraints.uniqueForNode("Sku").stream()
                            .noneMatch(ConstraintDefinition::composite),
                    "A single-property constraint has no tuple statistics");
        }

        @Test
        void compositeConstraintSurvivesDisabledCountingWithAnUnsetTupleCount() {
            // The constraint is authoritative; only the tuple count needs counting.
            var doc = new SchemaCollector(false, 1000).collect(neo4j.getBoltUrl(),
                    AuthTokens.basic("neo4j", ADMIN_PASSWORD), "neo4j", 2);
            var composite = compositeConstraints(doc.constraints(), "Listing");
            assertEquals(1, composite.size());
            assertNull(composite.getFirst().statistics().tupleDistinctCount(),
                    "Tuple counting was disabled — count must stay unset");
        }

        @Test
        void distinctCountingCanBeDisabled() {
            var doc = new SchemaCollector(false, 1000).collect(neo4j.getBoltUrl(),
                    AuthTokens.basic("neo4j", ADMIN_PASSWORD), "neo4j", 2);
            var metricEvent = findLabel(doc, "MetricEvent");
            var kind = findProperty(metricEvent, "kind");
            assertEquals(DistinctCount.unknown(), kind.statistics().distinctCount(),
                    "Distinct-value counting was disabled — count must stay unset");
            var person = findLabel(doc, "Person");
            assertEquals(DistinctCount.unknown(),
                    findProperty(person, "name").statistics().distinctCount(),
                    "The uniqueness-constraint shortcut must not fire when counting is disabled");
        }

        private static List<ConstraintDefinition> compositeConstraints(
                com.neo4j.skemadok.model.Constraints constraints, String label) {
            return constraints.uniqueForNode(label).stream()
                    .filter(ConstraintDefinition::composite)
                    .toList();
        }
    }

    @Nested
    class QuotedIdentifiers {

        @Test
        void labelWithSpaceAndBacktickIsCountedAndItsValuesDistinguished() {
            // 'Odd Label`Name' carries three nodes with two distinct kind values. Both queries interpolate the label, so both depend on backtick quoting plus backtick doubling — an unquoted count fails and leaves the population unknown.
            var odd = findLabel(collect(), "Odd Label`Name");
            assertEquals(3L, odd.statistics().nodeCount());
            var kind = findProperty(odd, "kind");
            assertEquals(DistinctCount.exact(2), kind.statistics().distinctCount());
        }
    }

    @Nested
    class CoverageContract {

        @Test
        void propertylessTagOwnsNoPropertyCounts() {
            // Counts stay with the owning label. A TAG that introduces no property has an empty property list, so the UI and seeder have nothing to generate for it.
            var doc = collect();
            for (var name : List.of("Featured", "Draft", "Published")) {
                var tag = findLabel(doc, name);
                assertEquals(LabelRole.TAG, tag.classification().role());
                assertTrue(tag.properties().isEmpty(),
                        "'%s' owns no properties — its counts belong to Article".formatted(name));
            }
        }

        @Test
        void hostCountCoversTaggedAndUntaggedNodes() {
            // Three tagged Article nodes plus the untagged Template. Node count and the distinct title count use the whole label population.
            var article = findLabel(collect(), "Article");
            assertEquals(4L, article.statistics().nodeCount(),
                    "Article includes the untagged node — a tag is not a separate population");
            assertEquals(DistinctCount.exact(4),
                    findProperty(article, "title").statistics().distinctCount(),
                    "Distinct titles come from tagged and untagged Article nodes alike");
        }

        @Test
        void hierarchyOwnedPropertyIsCountedOverTheChildPopulation() {
            // discount belongs to XSpecial. Its count uses XSpecial three nodes (two with a value), not the wider Widget population where XClearance adds a third value.
            var doc = collect();
            var xSpecial = findLabel(doc, "XSpecial");
            assertEquals(LabelRole.HIERARCHY, xSpecial.classification().role());
            assertEquals("Widget", xSpecial.classification().parent());
            assertEquals(3L, xSpecial.statistics().nodeCount());
            assertEquals(DistinctCount.exact(2),
                    findProperty(xSpecial, "discount").statistics().distinctCount());
        }
    }

    @Nested
    class Infrastructure {

        @Test
        void indexesAreCollectedWithoutError() {
            var doc = collect();
            assertNotNull(doc.indexes());
            // LOOKUP indexes have NULL labelsOrTypes/properties — verify no NPE
            assertFalse(doc.indexes().isEmpty(),
                    "At least the backing index for the uniqueness constraint should be present");
        }

        @Test
        void constraintTypesAreStoredNormalised() {
            // Whatever dialect the server reports (UNIQUENESS on 5.x, NODE_PROPERTY_UNIQUENESS on 25.x+), the stored type must be the canonical spelling so the JSON stays identical across server versions.
            var constraints = collect().constraints();
            assertFalse(constraints.isEmpty());
            for (var constraint : constraints) {
                assertEquals(ConstraintType.parse(constraint.type()).orElseThrow().name(),
                        constraint.type(),
                        "Constraint type '%s' is not stored in its canonical spelling"
                                .formatted(constraint.type()));
            }
        }

        @Test
        void databaseVersionIsPopulated() {
            var version = collect().database().version();
            assertNotNull(version);
            assertNotEquals("unknown", version, "Database version should resolve from dbms.components(); got 'unknown'");
        }

        @Test
        void databaseVersionIsMachineReadable() {
            // The drift report needs the version to enrich its message with something better than the raw string.
            assertTrue(ServerVersion.parse(collect().database().version()).isPresent(),
                    "dbms.components() version must parse into a ServerVersion");
        }

        @Test
        void collectedSchemaHasNoUnrecognisedElements() {
            // neo4j:latest is the version this collector is continuously validated against; any drift surfacing here is a real representation change to learn, not noise.
            var report = UnrecognisedElementsReport.from(collect());
            assertTrue(report.isEmpty(), "unexpected drift: " + report.items());
        }
    }

    @Nested
    class PropertyFreeLabels {

        @Test
        void propertyFreeLabelIsCollected() {
            // :Pending nodes have no properties, so db.schema.nodeTypeProperties() yields a null-propertyName row. The collector must not drop property-free labels.
            var label = findLabel(collect(), "Pending");
            assertTrue(label.properties().isEmpty(),
                    "Property-free label 'Pending' should be collected with an empty property list");
        }
    }

    @Nested
    class ParameterisedGroups {

        @Test
        void parameterisedGroupIsCollapsedToSingleGroupedEntry() {
            // 12 PROMOTED_N variants trigger the per-group scan path (threshold=2 in collect()).
            var promoted = findRel(collect(), "PROMOTED_");
            assertTrue(promoted.parameterised());
        }

        @Test
        void groupedEntryHasSummedCount() {
            assertEquals(12L, findRel(collect(), "PROMOTED_").statistics().count());
        }

        @Test
        void groupedEntryHasCorrectConnections() {
            var connections = findRel(collect(), "PROMOTED_").statistics().connections();
            assertEquals(1, connections.size());
            assertEquals(List.of("Buyer"), connections.getFirst().startLabels());
            assertEquals(List.of("Listing"), connections.getFirst().endLabels());
        }

        @Test
        void groupedEntryHasTwelveInstances() {
            assertEquals(12, findRel(collect(), "PROMOTED_").pattern().instances().size());
        }

        @Test
        void nonParameterisedTypeIsStillPresentWhenGroupScanPathIsActive() {
            // The per-group scan path also runs per-type queries for ungrouped types. WORKS_FOR is ungrouped and must still appear in the result.
            assertNotNull(findRel(collect(), "WORKS_FOR"));
        }
    }
}
