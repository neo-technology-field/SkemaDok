package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.GenerationPlans;
import com.neo4j.skemadok.generation.NodePropertyPlan;
import com.neo4j.skemadok.generation.PlaceholderValueGenerator;
import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.neo4j.skemadok.testing.CurrentModelFixtures.compositeConstraint;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.constraints;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.documentWith;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.entity;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.exactProperty;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.hierarchy;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.labels;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.property;
import static com.neo4j.skemadok.model.RelationshipTypes.empty;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Captures the property maps {@link SeedExecutor} sends to Bolt, without a database. The
 * executor's row building is the seam it shares with the bulk writer, and it owns the
 * synthetic {@link SeedExecutor#SEED_ID}.
 */
class SeedExecutorNodePropsTest {

    private static SeedExecutor executor() {
        return new SeedExecutor(mock(org.neo4j.driver.Driver.class),
                new PlaceholderValueGenerator(), SeedOptions.defaults());
    }

    private static Map<String, NodeLabel> labelsByName(SchemaDocument doc) {
        var labels = new LinkedHashMap<String, NodeLabel>();
        for (var label : doc.nodeLabels()) {
            labels.put(label.name(), label);
        }
        return labels;
    }

    private static Map<String, GenerationPlans> plansFor(SeedPlan.NodeCreate bucket,
                                                         SchemaDocument doc, SeedPlan plan) {
        var labels = labelsByName(doc);
        var plans = new HashMap<String, GenerationPlans>();
        for (var labelName : bucket.labels()) {
            plans.computeIfAbsent(labelName,
                    key -> GenerationPlans.forLabel(labels.get(key), plan.totalForLabel(key),
                            doc.constraints()));
        }
        return plans;
    }

    @Test
    void internalSeedIdCannotBeOverwrittenByASchemaProperty() {
        var internalId = exactProperty(SeedExecutor.SEED_ID, "String", true, 2);
        var person = entity("Person", 3, internalId, exactProperty("name", "String", true, 3));
        var doc = documentWith(labels(person), empty(), Constraints.empty(), List.of(), List.of());
        var plan = new SchemaSeeder().plan(doc, SeedOptions.defaults().withScale(1d));
        var bucket = plan.nodeCreates().getFirst();
        var propertyPlan = NodePropertyPlan.forBucket(bucket.labels(), labelsByName(doc));
        var plans = plansFor(bucket, doc, plan);
        var executor = executor();

        for (long position = 0; position < bucket.count(); position++) {
            var props = executor.buildNodeProps(bucket, position, propertyPlan, plans);
            assertEquals(bucket.seedIdStart() + position, props.get(SeedExecutor.SEED_ID),
                    "the synthetic ID must stay numeric, global and contiguous at position " + position);
        }
    }

    @Test
    void duplicatePropertyDefinitionUsesTheRootValueAndContinuousIndex() {
        var person = entity("Person", 6, exactProperty("code", "String", true, 6));
        var employee = hierarchy("Employee", 3, "Person",
                exactProperty("code", "Long", true, 2),
                exactProperty("badge", "String", true, 3));
        var doc = documentWith(labels(person, employee), empty(), Constraints.empty(),
                List.of(), List.of());
        var plan = new SchemaSeeder().plan(doc, SeedOptions.defaults().withScale(1d));
        var executor = executor();

        var employeeBucket = plan.nodeCreates().stream()
                .filter(bucket -> bucket.labels().equals(List.of("Person", "Employee")))
                .findFirst().orElseThrow();
        var employeeProps = rowProps(executor, employeeBucket, doc, plan);
        assertEquals(List.of("value_0", "value_1", "value_2"),
                employeeProps.stream().map(props -> props.get("code")).toList());
        assertEquals(List.of("value_0", "value_1", "value_2"),
                employeeProps.stream().map(props -> props.get("badge")).toList());

        var plainBucket = plan.nodeCreates().stream()
                .filter(bucket -> bucket.labels().equals(List.of("Person")))
                .findFirst().orElseThrow();
        var plainProps = rowProps(executor, plainBucket, doc, plan);
        assertEquals(List.of("value_3", "value_4", "value_5"),
                plainProps.stream().map(props -> props.get("code")).toList(),
                "the root label's index must continue across the bucket split");
    }

    @Test
    void regionChannelFixtureProducesSixUniqueTuplesWithExactCountsAcrossBothBuckets() {
        var person = entity("Person", 6,
                exactProperty("region", "String", true, 2),
                exactProperty("channel", "String", true, 4));
        var employee = hierarchy("Employee", 3, "Person");
        var constraint = compositeConstraint("person_region_channel", "Person",
                "region", "channel");
        var doc = documentWith(labels(person, employee), empty(),
                constraints(constraint), List.of(), List.of());
        var plan = new SchemaSeeder().plan(doc, SeedOptions.defaults().withScale(1d));
        var executor = executor();

        var tuples = new HashSet<String>();
        var regions = new HashSet<Object>();
        var channels = new HashSet<Object>();
        var personIndices = new ArrayList<Long>();

        for (var bucket : plan.nodeCreates()) {
            var propertyPlan = NodePropertyPlan.forBucket(bucket.labels(), labelsByName(doc));
            var plans = plansFor(bucket, doc, plan);
            for (long position = 0; position < bucket.count(); position++) {
                var props = executor.buildNodeProps(bucket, position, propertyPlan, plans);
                var region = props.get("region");
                var channel = props.get("channel");
                tuples.add(region + "|" + channel);
                regions.add(region);
                channels.add(channel);
                personIndices.add(bucket.indexForLabel("Person", position));
            }
        }

        assertEquals(6, tuples.size(), "the six rows must have six unique member tuples");
        assertEquals(2, regions.size(), "region must realise its exact count of two");
        assertEquals(4, channels.size(), "channel must realise its exact count of four");
        assertEquals(List.of(0L, 1L, 2L, 3L, 4L, 5L), personIndices,
                "the owning Person index continues across the plain and Employee buckets");
    }

    @Test
    void g01MigratedPersonFixtureProducesSixUniqueSourceExternalTuplesAcrossBothBuckets() {
        var doc = CurrentModelFixtures.migratedDocument();
        var plan = new SchemaSeeder().plan(doc, SeedOptions.defaults().withScale(1d));
        var executor = executor();

        var tuples = new HashSet<String>();
        var sources = new HashSet<Object>();
        var externals = new HashSet<Object>();
        var personIndices = new ArrayList<Long>();
        var bucketCounts = new LinkedHashMap<List<String>, Long>();

        for (var bucket : plan.nodeCreates()) {
            bucketCounts.put(bucket.labels(), bucket.count());
            var propertyPlan = NodePropertyPlan.forBucket(bucket.labels(), labelsByName(doc));
            var plans = plansFor(bucket, doc, plan);
            for (long position = 0; position < bucket.count(); position++) {
                var props = executor.buildNodeProps(bucket, position, propertyPlan, plans);
                var source = props.get("source");
                var external = props.get("external");
                tuples.add(source + "|" + external);
                sources.add(source);
                externals.add(external);
                personIndices.add(bucket.indexForLabel("Person", position));
            }
        }

        assertEquals(6, tuples.size(), "the six rows must have six unique member tuples");
        assertEquals(2, sources.size(), "source must realise its exact count of two");
        assertEquals(4, externals.size(), "external must realise its exact count of four");
        assertEquals(List.of(0L, 1L, 2L, 3L, 4L, 5L), personIndices,
                "the owning Person index continues across the plain and Employee buckets");
        assertEquals(2L, bucketCounts.get(List.of("Person", "Employee")));
        assertEquals(4L, bucketCounts.get(List.of("Person")));
    }

    private static List<Map<String, Object>> rowProps(SeedExecutor executor, SeedPlan.NodeCreate bucket,
                                                      SchemaDocument doc, SeedPlan plan) {
        var propertyPlan = NodePropertyPlan.forBucket(bucket.labels(), labelsByName(doc));
        var plans = plansFor(bucket, doc, plan);
        var rows = new ArrayList<Map<String, Object>>();
        for (long position = 0; position < bucket.count(); position++) {
            rows.add(executor.buildNodeProps(bucket, position, propertyPlan, plans));
        }
        return rows;
    }
}
