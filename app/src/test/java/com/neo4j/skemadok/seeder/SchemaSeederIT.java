package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end seeding against a real Neo4j instance.
 *
 * <p>Each test recreates a fixture {@link SchemaDocument}, runs the seeder against a
 * TestContainers Neo4j, and asserts that node and relationship counts match the planned
 * targets. Each test calls {@code --drop} first so the container can be shared.
 */
@Testcontainers
class SchemaSeederIT {

    private static final String ADMIN_PASSWORD = "test-password";
    @Container
    static final Neo4jContainer<?> neo4j = new Neo4jContainer<>("neo4j:latest")
            .withAdminPassword(ADMIN_PASSWORD);
    private static final String DATABASE = "neo4j";

    private static SeedPlan runSeed(SchemaDocument doc, SeedOptions options) {
        var seeder = new SchemaSeeder();
        try (var driver = openDriver()) {
            return seeder.seed(driver, doc, options);
        }
    }

    private static SeedOptions defaults() {
        return SeedOptions.defaults().withDatabase(DATABASE);
    }

    private static SchemaDocument simpleSchema() {
        var person = CurrentModelFixtures.entity("Person", 100,
                CurrentModelFixtures.property("id", "String", false),
                CurrentModelFixtures.property("email", "String", false),
                CurrentModelFixtures.property("name", "String", false));
        var company = CurrentModelFixtures.entity("Company", 20,
                CurrentModelFixtures.property("id", "String", false));
        var worksAt = CurrentModelFixtures.relationship("WORKS_AT", 50,
                CurrentModelFixtures.connection(List.of("Person"), List.of("Company"), 50));
        var constraints = CurrentModelFixtures.constraints(
                CurrentModelFixtures.nodeConstraint("person_id_unique", "UNIQUENESS", "Person", "id"),
                CurrentModelFixtures.nodeConstraint("person_email_unique", "UNIQUENESS", "Person", "email"));
        return new SchemaDocument(null, null, new DatabaseMetadata(neo4j.getBoltUrl(), DATABASE, "5.x"),
                NodeLabels.of(List.of(person, company)),
                RelationshipTypes.of(List.of(worksAt)), constraints, List.of(), List.of());
    }

    private static SchemaDocument hierarchySchema() {
        var person = CurrentModelFixtures.entity("Person", 100,
                CurrentModelFixtures.property("id", "String", false));
        var employee = CurrentModelFixtures.hierarchy("Employee", 40, "Person",
                CurrentModelFixtures.property("employeeNumber", "Long", false),
                CurrentModelFixtures.exactProperty("orgUnit", "String", false, 35));
        var manager = CurrentModelFixtures.hierarchy("Manager", 10, "Employee",
                CurrentModelFixtures.property("managerCode", "String", false));
        var constraints = CurrentModelFixtures.constraints(
                CurrentModelFixtures.nodeConstraint("person_id_unique", "UNIQUENESS", "Person", "id"),
                CurrentModelFixtures.nodeConstraint("employee_number_unique", "UNIQUENESS",
                        "Employee", "employeeNumber"));
        return new SchemaDocument(null, null, new DatabaseMetadata(neo4j.getBoltUrl(), DATABASE, "5.x"),
                NodeLabels.of(List.of(person, employee, manager)),
                RelationshipTypes.empty(), constraints, List.of(), List.of());
    }

    private static SchemaDocument tagSchema() {
        var person = CurrentModelFixtures.entity("Person", 50,
                CurrentModelFixtures.property("id", "String", false));
        var vip = CurrentModelFixtures.tag("VIP", 10, "Person");
        var constraints = CurrentModelFixtures.constraints(
                CurrentModelFixtures.nodeConstraint("person_id_unique", "UNIQUENESS", "Person", "id"));
        return new SchemaDocument(null, null, new DatabaseMetadata(neo4j.getBoltUrl(), DATABASE, "5.x"),
                NodeLabels.of(List.of(person, vip)), RelationshipTypes.empty(), constraints,
                List.of(), List.of());
    }

    /**
     * A label with a composite uniqueness constraint. It has 12 nodes, with 3 distinct src values and 4
     * distinct ext values. The product of 12 equals the node count, as it does for a source database
     * with unique (src, ext) tuples.
     */
    private static SchemaDocument compositeSchema() {
        var listing = CurrentModelFixtures.entity("Listing", 12,
                CurrentModelFixtures.exactProperty("src", "String", false, 3),
                CurrentModelFixtures.exactProperty("ext", "String", false, 4));
        var constraints = CurrentModelFixtures.constraints(
                CurrentModelFixtures.compositeConstraint("listing_ref", "Listing", "ext", "src"));
        return new SchemaDocument(null, null, new DatabaseMetadata(neo4j.getBoltUrl(), DATABASE, "5.x"),
                NodeLabels.of(List.of(listing)), RelationshipTypes.empty(), constraints,
                List.of(), List.of());
    }

    /**
     * Six nodes with member counts 2 and 4: an incomplete combination, since the product (8)
     * leaves room the run does not use. Every member's own count must still be reproduced.
     * The group is declared in the reverse of the property order to keep member order out of
     * the traversal.
     */
    private static SchemaDocument incompleteCompositeSchema() {
        var listing = CurrentModelFixtures.entity("Listing", 6,
                CurrentModelFixtures.exactProperty("region", "String", false, 2),
                CurrentModelFixtures.exactProperty("channel", "String", false, 4));
        var constraints = CurrentModelFixtures.constraints(
                CurrentModelFixtures.compositeConstraint("listing_region_channel", "Listing",
                        "channel", "region"));
        return new SchemaDocument(null, null, new DatabaseMetadata(neo4j.getBoltUrl(), DATABASE, "5.x"),
                NodeLabels.of(List.of(listing)), RelationshipTypes.empty(), constraints,
                List.of(), List.of());
    }

    // helpers

    private static Driver openDriver() {
        return GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", ADMIN_PASSWORD));
    }

    private static long distinctCount(Session session, String label, String property) {
        return session.run("MATCH (n:`" + label + "`) RETURN count(DISTINCT n.`" + property + "`) AS c")
                .single().get("c").asLong();
    }

    private static long countNodes(Session session, String label) {
        return session.run("MATCH (n:`" + label + "`) RETURN count(n) AS c")
                .single().get("c").asLong();
    }

    private static long countAllNodes(Session session) {
        return session.run("MATCH (n) RETURN count(n) AS c").single().get("c").asLong();
    }

    private static long countRels(Session session, String relType) {
        return session.run("MATCH ()-[r:`" + relType + "`]->() RETURN count(r) AS c")
                .single().get("c").asLong();
    }

    private static long nodesWithSeedId(Session session) {
        return session.run("MATCH (n) WHERE n.__seedId IS NOT NULL RETURN count(n) AS c")
                .single().get("c").asLong();
    }

    private static List<String> constraintNames(Session session) {
        return session.run("SHOW CONSTRAINTS YIELD name")
                .list(r -> r.get("name").asString());
    }

    private static List<String> indexNames(Session session) {
        return session.run("SHOW INDEXES YIELD name")
                .list(r -> r.get("name").asString());
    }

    private static long planRel(SeedPlan plan, String relType) {
        return plan.rels().stream()
                .filter(r -> r.relType().equals(relType))
                .findFirst().orElseThrow().target();
    }

    @Test
    void seedsLabelsRelationshipsAndConstraintsAtScaleOne() {
        var doc = simpleSchema();

        var plan = runSeed(doc, defaults().withDrop(true).withScale(1d));

        try (var driver = openDriver(); var session = driver.session()) {
            assertThat(countNodes(session, "Person")).isEqualTo(plan.totalForLabel("Person"));
            assertThat(countNodes(session, "Company")).isEqualTo(plan.totalForLabel("Company"));
            assertThat(countRels(session, "WORKS_AT")).isEqualTo(planRel(plan, "WORKS_AT"));

            // id values are populated via the unique-by-index generator.
            var sampleId = session.run("MATCH (p:Person) RETURN p.id AS id LIMIT 1")
                    .single().get("id").asString();
            assertThat(sampleId).isNotEmpty();

            // Both uniqueness constraints (id, email) from the document are present in the seeded database.
            assertThat(constraintNames(session)).contains("person_id_unique", "person_email_unique");

            // Non-id unique property has no duplicates after seeding.
            var emailDuplicates = session.run(
                            "MATCH (p:Person) WITH p.email AS email, count(*) AS c "
                                    + "WHERE c > 1 RETURN count(*) AS dups")
                    .single().get("dups").asLong();
            assertThat(emailDuplicates).isZero();

            // __seedId is cleaned up after seeding.
            assertThat(nodesWithSeedId(session)).isZero();

            // The synthetic seed-id index is dropped after seeding.
            assertThat(indexNames(session)).doesNotContain("skemadok_seed_id_Person");
        }
    }

    @Test
    void compositeGroupMembersSeedUniqueTuplesWhileCyclingPerProperty() {
        var doc = compositeSchema();

        runSeed(doc, defaults().withDrop(true).withScale(1d));

        try (var driver = openDriver(); var session = driver.session()) {
            assertThat(countNodes(session, "Listing")).isEqualTo(12);

            // The composite constraint is present and satisfied: 12 nodes, 12 distinct tuples.
            assertThat(constraintNames(session)).contains("listing_ref");
            var tuples = session.run("MATCH (l:Listing) "
                            + "RETURN count(DISTINCT l.src + '|' + l.ext) AS t")
                    .single().get("t").asLong();
            assertThat(tuples).isEqualTo(12);

            // Per-property cardinality reproduced: src cycles within 3, ext within 4.
            var srcs = session.run("MATCH (l:Listing) RETURN count(DISTINCT l.src) AS c")
                    .single().get("c").asLong();
            assertThat(srcs).isEqualTo(3);
            var exts = session.run("MATCH (l:Listing) RETURN count(DISTINCT l.ext) AS c")
                    .single().get("c").asLong();
            assertThat(exts).isEqualTo(4);
        }
    }

    @Test
    void incompleteCompositeCombinationStillReproducesEveryMemberCount() {
        var doc = incompleteCompositeSchema();

        runSeed(doc, defaults().withDrop(true).withScale(1d));

        try (var driver = openDriver(); var session = driver.session()) {
            assertThat(countNodes(session, "Listing")).isEqualTo(6);
            assertThat(constraintNames(session)).contains("listing_region_channel");

            // Six distinct tuples below a product of eight.
            var tuples = session.run("MATCH (l:Listing) "
                            + "RETURN count(DISTINCT l.region + '|' + l.channel) AS t")
                    .single().get("t").asLong();
            assertThat(tuples).isEqualTo(6);

            // Both per-property counts survive, not just the leading one.
            assertThat(distinctCount(session, "Listing", "region")).isEqualTo(2);
            assertThat(distinctCount(session, "Listing", "channel")).isEqualTo(4);
        }
    }

    @Test
    void downScaleProducesProportionallyFewerNodesAndRels() {
        var doc = simpleSchema();

        var plan = runSeed(doc, defaults().withDrop(true).withScale(0.1d));

        try (var driver = openDriver(); var session = driver.session()) {
            assertThat(countNodes(session, "Person")).isEqualTo(plan.totalForLabel("Person"));
            assertThat(countNodes(session, "Company")).isEqualTo(plan.totalForLabel("Company"));
            assertThat(countRels(session, "WORKS_AT")).isEqualTo(planRel(plan, "WORKS_AT"));
        }
    }

    @Test
    void dryRunDoesNotWriteAnything() {
        var doc = simpleSchema();

        try (var driver = openDriver(); var session = driver.session()) {
            session.run("MATCH (n) DETACH DELETE n").consume();
        }
        var seeder = new SchemaSeeder();
        var plan = seeder.plan(doc, defaults().withDryRun(true).withScale(1d));
        assertThat(plan.nodeCreates()).isNotEmpty();

        try (var driver = openDriver(); var session = driver.session()) {
            assertThat(countAllNodes(session)).isZero();
        }
    }

    @Test
    void hierarchyChildrenCarryEveryAncestorLabelInTheChain() {
        var doc = hierarchySchema();

        runSeed(doc, defaults().withDrop(true).withScale(1d));

        try (var driver = openDriver(); var session = driver.session()) {
            // Total Person count = 100.
            assertThat(countNodes(session, "Person")).isEqualTo(100L);
            // Employee count (subset of Person) = 40.
            assertThat(countNodes(session, "Employee")).isEqualTo(40L);
            // Manager count (subset of Employee) = 10.
            assertThat(countNodes(session, "Manager")).isEqualTo(10L);

            // Every Employee is also a Person.
            var employeesNotPersons = session.run(
                            "MATCH (n:Employee) WHERE NOT n:Person RETURN count(n) AS c")
                    .single().get("c").asLong();
            assertThat(employeesNotPersons).isZero();

            // Every Manager is also an Employee and a Person.
            var managersNotEmployees = session.run(
                            "MATCH (n:Manager) WHERE NOT n:Employee OR NOT n:Person RETURN count(n) AS c")
                    .single().get("c").asLong();
            assertThat(managersNotEmployees).isZero();

            // Sub-label uniqueness constraint enforced (employeeNumber unique across Employees).
            assertThat(constraintNames(session)).contains("employee_number_unique");
            var duplicateEmployeeNumbers = session.run(
                            "MATCH (e:Employee) WITH e.employeeNumber AS n, count(*) AS c "
                                    + "WHERE c > 1 RETURN count(*) AS dups")
                    .single().get("dups").asLong();
            assertThat(duplicateEmployeeNumbers).isZero();

            // __seedId removed from every label including Employee and Manager.
            assertThat(nodesWithSeedId(session)).isZero();
        }
    }

    @Test
    void ordinaryExactCountPropertyOnAHierarchyCyclesAcrossBuckets() {
        var doc = hierarchySchema();

        runSeed(doc, defaults().withDrop(true).withScale(1d));

        try (var driver = openDriver(); var session = driver.session()) {
            // Employee rows use two buckets: 30 Employee-only nodes, then 10 in the Manager bucket. The per-label index runs across the label range, so the captured count of 35 appears across both buckets.
            assertThat(countNodes(session, "Employee")).isEqualTo(40L);
            assertThat(distinctCount(session, "Employee", "orgUnit")).isEqualTo(35);

            var employeesWithoutOrgUnit = session.run(
                            "MATCH (e:Employee) WHERE e.orgUnit IS NULL RETURN count(e) AS c")
                    .single().get("c").asLong();
            assertThat(employeesWithoutOrgUnit).isZero();

            var managersWithoutOrgUnit = session.run(
                            "MATCH (m:Manager) WHERE m.orgUnit IS NULL RETURN count(m) AS c")
                    .single().get("c").asLong();
            assertThat(managersWithoutOrgUnit).isZero();
        }
    }

    @Test
    void tagsAreAppliedOnTopOfExistingEntities() {
        var doc = tagSchema();

        runSeed(doc, defaults().withDrop(true).withScale(1d));

        try (var driver = openDriver(); var session = driver.session()) {
            assertThat(countNodes(session, "Person")).isEqualTo(50L);
            assertThat(countNodes(session, "VIP")).isEqualTo(10L);

            // Every VIP is also a Person.
            var vipsNotPersons = session.run(
                            "MATCH (n:VIP) WHERE NOT n:Person RETURN count(n) AS c")
                    .single().get("c").asLong();
            assertThat(vipsNotPersons).isZero();

            assertThat(nodesWithSeedId(session)).isZero();
        }
    }
}
