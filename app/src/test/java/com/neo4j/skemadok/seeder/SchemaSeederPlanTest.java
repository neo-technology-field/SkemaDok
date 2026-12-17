package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.ConstraintDdl;
import com.neo4j.skemadok.generation.IndexDdl;
import com.neo4j.skemadok.generation.Scaling;
import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.EntityKind;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.neo4j.skemadok.testing.CurrentModelFixtures.connection;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.constraints;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.documentWith;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.entity;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.hierarchy;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.index;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.labels;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.nodeConstraint;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.parameterised;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.property;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.relationship;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.tag;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.types;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaSeederPlanTest {

    private final SchemaSeeder seeder = new SchemaSeeder();

    private static SchemaDocument newDoc(NodeLabel... labels) {
        return documentWith(labels(labels), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of());
    }

    private static SchemaDocument docWith(NodeLabel[] labels, RelationshipType... relationships) {
        return documentWith(labels(labels), CurrentModelFixtures.types(relationships),
                Constraints.empty(), List.of(), List.of());
    }

    private static long relTarget(SeedPlan plan, String relType) {
        return plan.rels().stream()
                .filter(p -> p.relType().equals(relType))
                .findFirst().orElseThrow().target();
    }

    private static SeedPlan.RelPlan planRelByType(SeedPlan plan, String relType) {
        return plan.rels().stream()
                .filter(p -> p.relType().equals(relType))
                .findFirst().orElse(null);
    }

    private static SeedPlan.NodeCreate bucketForLabels(SeedPlan plan, List<String> labels) {
        return plan.nodeCreates().stream()
                .filter(bucket -> bucket.labels().equals(labels))
                .findFirst().orElse(null);
    }

    @Test
    void linearDownScaleAppliedToBothNodesAndRelationships() {
        var doc = docWith(new NodeLabel[]{entity("Person", 1_000), entity("Company", 100)},
                relationship("WORKS_AT", 500,
                        connection(List.of("Person"), List.of("Company"), 500)));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(0.1d));

        assertEquals(100L, plan.totalForLabel("Person"));
        assertEquals(10L, plan.totalForLabel("Company"));
        assertEquals(50L, relTarget(plan, "WORKS_AT"));
    }

    @Test
    void atLeastOneNodeRetainedWhenScaleRoundsToZero() {
        var plan = seeder.plan(newDoc(entity("Rare", 3)), SeedOptions.defaults().withScale(0.01d));
        assertEquals(1L, plan.totalForLabel("Rare"));
    }

    @Test
    void connectionTargetCappedAtEndpointProduct() {
        var doc = docWith(new NodeLabel[]{entity("A", 200), entity("B", 200)},
                relationship("R", 1_000, connection(List.of("A"), List.of("B"), 1_000)));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(0.01d));

        assertEquals(2L, plan.totalForLabel("A"));
        assertEquals(2L, plan.totalForLabel("B"));
        assertEquals(4L, relTarget(plan, "R"));
    }

    @Test
    void upscaleProducesProportionallyMoreNodesAndRels() {
        var doc = docWith(new NodeLabel[]{entity("Person", 100)},
                relationship("KNOWS", 250, connection(List.of("Person"), List.of("Person"), 250)));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(10d));

        assertEquals(1_000L, plan.totalForLabel("Person"));
        assertEquals(2_500L, relTarget(plan, "KNOWS"));
    }

    @Test
    void parameterisedRelTypesUnrollOneRelPlanPerInstance() {
        var instances = List.of("PROMOTED_2024_Q1", "PROMOTED_2024_Q2",
                "PROMOTED_2024_Q3", "PROMOTED_2024_Q4");
        var doc = docWith(new NodeLabel[]{entity("Person", 100), entity("Department", 50)},
                parameterised("PROMOTED", 400, instances, instances,
                        connection(List.of("Person"), List.of("Department"), 400)));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        for (var instance : instances) {
            assertEquals(100L, relTarget(plan, instance), "instance=" + instance);
        }
        assertNull(planRelByType(plan, "PROMOTED"), "the family entry itself must not produce a plan");
    }

    @Test
    void connectionToUnknownLabelIsSkipped() {
        var doc = docWith(new NodeLabel[]{entity("Person", 100)},
                relationship("HAUNTS", 10,
                        connection(List.of("Ghost"), List.of("Person"), 10)));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        assertTrue(plan.rels().isEmpty());
    }

    @Test
    void multiLabelConnectionUsesFirstSortedLabelEachSide() {
        var doc = docWith(new NodeLabel[]{entity("Person", 100), entity("Holder", 100),
                        entity("Asset", 50), entity("Resource", 50)},
                relationship("OWNS", 30,
                        connection(List.of("Person", "Holder"), List.of("Asset", "Resource"), 30)));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        var entry = planRelByType(plan, "OWNS");
        assertEquals("Holder", entry.startLabel());
        assertEquals("Asset", entry.endLabel());
    }

    @Test
    void hierarchyChildCarvesNodesOutOfParentTotal() {
        var doc = newDoc(entity("Person", 100), hierarchy("Employee", 40, "Person"));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        assertEquals(100L, plan.totalForLabel("Person"));
        assertEquals(40L, plan.totalForLabel("Employee"));

        var withSub = bucketForLabels(plan, List.of("Person", "Employee"));
        assertNotNull(withSub);
        assertEquals(40L, withSub.count());

        var plain = bucketForLabels(plan, List.of("Person"));
        assertNotNull(plain);
        assertEquals(60L, plain.count());
    }

    @Test
    void multipleHierarchyChildrenOfSameParent() {
        var doc = newDoc(entity("Person", 1_000), hierarchy("Employee", 400, "Person"),
                hierarchy("Customer", 200, "Person"));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        assertEquals(1_000L, plan.totalForLabel("Person"));
        assertEquals(400L, plan.totalForLabel("Employee"));
        assertEquals(200L, plan.totalForLabel("Customer"));
        assertEquals(400L, bucketForLabels(plan, List.of("Person")).count());
    }

    @Test
    void multiLevelHierarchyChainAppliesEveryAncestorLabel() {
        var doc = newDoc(entity("Person", 1_000), hierarchy("Employee", 400, "Person"),
                hierarchy("Manager", 50, "Employee"));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        assertEquals(1_000L, plan.totalForLabel("Person"));
        assertEquals(400L, plan.totalForLabel("Employee"));
        assertEquals(50L, plan.totalForLabel("Manager"));

        var managerBucket = bucketForLabels(plan, List.of("Person", "Employee", "Manager"));
        assertNotNull(managerBucket);
        assertEquals(50L, managerBucket.count());

        var plainEmployee = bucketForLabels(plan, List.of("Person", "Employee"));
        assertNotNull(plainEmployee);
        assertEquals(350L, plainEmployee.count());
    }

    @Test
    void hierarchyWithoutParentAborts() {
        var doc = newDoc(entity("Person", 100), hierarchy("Orphan", 10, null));

        var failure = assertThrows(IllegalStateException.class,
                () -> seeder.plan(doc, SeedOptions.defaults().withScale(1d)));
        assertTrue(failure.getMessage().contains("Orphan"));
    }

    @Test
    void hierarchyExtendingMissingLabelAborts() {
        var doc = newDoc(hierarchy("Manager", 10, "PersonThatDoesNotExist"));

        var failure = assertThrows(IllegalStateException.class,
                () -> seeder.plan(doc, SeedOptions.defaults().withScale(1d)));
        assertTrue(failure.getMessage().contains("PersonThatDoesNotExist"));
    }

    @Test
    void hierarchyExtendsCycleAborts() {
        var doc = newDoc(hierarchy("A", 10, "B"), hierarchy("B", 10, "A"));

        var failure = assertThrows(IllegalStateException.class,
                () -> seeder.plan(doc, SeedOptions.defaults().withScale(1d)));
        assertTrue(failure.getMessage().toLowerCase().contains("cycle"));
    }

    @Test
    void tagApplicationProducesProportionalHostCounts() {
        var doc = newDoc(entity("Person", 600), entity("Company", 400),
                tag("VIP", 100, "Person", "Company"));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        assertEquals(100L, plan.totalForLabel("VIP"));
        assertEquals(1, plan.tagApplies().size());
        var apply = plan.tagApplies().getFirst();
        assertEquals(60L, apply.hostCounts().get("Person"));
        assertEquals(40L, apply.hostCounts().get("Company"));
    }

    @Test
    void tagApplicationClampsToHostSize() {
        var doc = newDoc(entity("Person", 10), tag("VIP", 100, "Person"));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        assertEquals(10L, plan.totalForLabel("VIP"));
    }

    @Test
    void tagWithoutTaggedEntitiesAborts() {
        var doc = newDoc(entity("Person", 100), tag("AggregatedBOM", 200));

        var failure = assertThrows(IllegalStateException.class,
                () -> seeder.plan(doc, SeedOptions.defaults().withScale(1d)));
        assertTrue(failure.getMessage().contains("AggregatedBOM"));
        assertTrue(failure.getMessage().contains("taggedEntities"));
    }

    @Test
    void manuallyClassifiedTagOwningPropertiesAborts() {
        var doc = documentWith(
                labels(entity("Person", 100),
                        CurrentModelFixtures.label("VIP", 10,
                                com.neo4j.skemadok.model.LabelRole.TAG, null,
                                List.of("Person"),
                                property("tier", "String", true),
                                property("since", "String", true))),
                RelationshipTypes.empty(), Constraints.empty(), List.of(), List.of());

        var failure = assertThrows(IllegalStateException.class,
                () -> new SchemaSeeder().plan(doc, SeedOptions.defaults().withScale(1d)));

        assertTrue(failure.getMessage().contains("VIP"));
        assertTrue(failure.getMessage().contains("tier"));
        assertTrue(failure.getMessage().contains("since"));
    }

    @Test
    void multipleSchemaErrorsAreReportedTogether() {
        var doc = newDoc(tag("OrphanTag", 5), hierarchy("Manager", 5, "Ghost"));

        var failure = assertThrows(IllegalStateException.class,
                () -> seeder.plan(doc, SeedOptions.defaults().withScale(1d)));
        assertTrue(failure.getMessage().contains("OrphanTag"));
        assertTrue(failure.getMessage().contains("Ghost"));
        assertTrue(failure.getMessage().contains("TAG labels missing taggedEntities"));
        assertTrue(failure.getMessage().contains("HIERARCHY labels with broken extends chain"));
    }

    @Test
    void relationshipWithEmptyEndpointPoolIsRecordedAsSkipped() {
        var doc = docWith(new NodeLabel[]{entity("Person", 10)},
                relationship("HAUNTS", 5,
                        connection(List.of("Ghost"), List.of("Person"), 5)));

        var plan = seeder.plan(doc, SeedOptions.defaults().withScale(1d));

        assertTrue(plan.rels().isEmpty());
        assertEquals(1, plan.skippedRels().size());
        var skipped = plan.skippedRels().getFirst();
        assertEquals("HAUNTS", skipped.relType());
        assertTrue(skipped.reason().contains("Ghost"));
    }

    @Test
    void scaledNodeCountClampsAtOneForPositiveSources() {
        assertEquals(0L, Scaling.scaledNodeCount(0L, 0.5d));
        assertEquals(1L, Scaling.scaledNodeCount(2L, 0.001d));
        assertEquals(50L, Scaling.scaledNodeCount(100L, 0.5d));
    }

    @Test
    void saturatingMultiplyAvoidsOverflow() {
        assertEquals(Long.MAX_VALUE, Scaling.saturatingMultiply(Long.MAX_VALUE, 2L));
        assertEquals(0L, Scaling.saturatingMultiply(0L, 1_000_000L));
        assertEquals(12L, Scaling.saturatingMultiply(3L, 4L));
    }

    @Test
    void uniquenessConstraintDdlUsesRequireIsUnique() {
        var constraint = nodeConstraint("c1", "UNIQUENESS", "Person", "id");
        assertEquals("CREATE CONSTRAINT `c1` IF NOT EXISTS FOR (n:`Person`) REQUIRE n.`id` IS UNIQUE",
                ConstraintDdl.build(constraint));
    }

    @Test
    void cypher25UniquenessSpellingsRenderRequireIsUnique() {
        var node = nodeConstraint("c1", "NODE_PROPERTY_UNIQUENESS", "Person", "id");
        assertEquals("CREATE CONSTRAINT `c1` IF NOT EXISTS FOR (n:`Person`) REQUIRE n.`id` IS UNIQUE",
                ConstraintDdl.build(node));

        var rel = CurrentModelFixtures.relationshipConstraint(
                "c2", "RELATIONSHIP_PROPERTY_UNIQUENESS", "KNOWS", "order");
        assertEquals("CREATE CONSTRAINT `c2` IF NOT EXISTS FOR ()-[r:`KNOWS`]-() "
                        + "REQUIRE r.`order` IS UNIQUE",
                ConstraintDdl.build(rel));
    }

    @Test
    void compositeNodeKeyConstraintRendersTuple() {
        var constraint = nodeConstraint("k1", "NODE_KEY", "Person", "firstName", "lastName");
        assertEquals("CREATE CONSTRAINT `k1` IF NOT EXISTS FOR (n:`Person`) "
                        + "REQUIRE (n.`firstName`, n.`lastName`) IS NODE KEY",
                ConstraintDdl.build(constraint));
    }

    @Test
    void rangeIndexDdlOnNodeProperty() {
        var value = index("i1", "RANGE", EntityKind.NODE, List.of("Person"), List.of("email"));
        assertEquals("CREATE RANGE INDEX `i1` IF NOT EXISTS FOR (n:`Person`) ON (n.`email`)",
                IndexDdl.build(value));
    }

    @Test
    void lookupIndexSkipped() {
        var value = index("lookup", "LOOKUP", EntityKind.NODE, List.of(), List.of());
        assertNull(IndexDdl.build(value));
    }
}
