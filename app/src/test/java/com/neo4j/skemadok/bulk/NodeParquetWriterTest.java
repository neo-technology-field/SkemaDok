package com.neo4j.skemadok.bulk;

import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.generation.GenerationPlans;
import com.neo4j.skemadok.generation.NodeIdRange;
import com.neo4j.skemadok.generation.PlaceholderValueGenerator;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.apache.parquet.column.page.PageReadStore;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.convert.GroupRecordConverter;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.ColumnIOFactory;
import org.apache.parquet.io.LocalInputFile;
import org.apache.parquet.schema.Type;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Round-trip tests for the Parquet node writer. Rows are read back with
 * {@link ParquetReader} and {@link GroupReadSupport}, so the assertions inspect what
 * neo4j-admin would import rather than mocking the value generator.
 */
class NodeParquetWriterTest {

    private static Property prop(String name, String type, Long distinct) {
        return prop(name, type, distinct, false);
    }

    private static Property prop(String name, String type, Long distinct, boolean capped) {
        if (distinct == null) {
            return com.neo4j.skemadok.testing.CurrentModelFixtures.property(name, type, true);
        }
        return capped
                ? com.neo4j.skemadok.testing.CurrentModelFixtures.lowerBoundProperty(name, type, true, distinct)
                : com.neo4j.skemadok.testing.CurrentModelFixtures.exactProperty(name, type, true, distinct);
    }

    private static NodeLabel label(String name, long nodeCount, LabelRole role, Property... properties) {
        return com.neo4j.skemadok.testing.CurrentModelFixtures.label(
                name, nodeCount, role, null, List.of(), properties);
    }

    private static NodeLabel hierarchy(String name, long nodeCount, String parent, Property... properties) {
        return com.neo4j.skemadok.testing.CurrentModelFixtures.label(
                name, nodeCount, LabelRole.HIERARCHY, parent, List.of(), properties);
    }

    private static NodeLabel tag(String name, long nodeCount, List<String> hosts) {
        return com.neo4j.skemadok.testing.CurrentModelFixtures.label(
                name, nodeCount, LabelRole.TAG, null, hosts);
    }

    private static SchemaDocument docOf(NodeLabel... labels) {
        return com.neo4j.skemadok.testing.CurrentModelFixtures.documentWith(
                com.neo4j.skemadok.testing.CurrentModelFixtures.labels(labels),
                RelationshipTypes.empty(), Constraints.empty(), List.of(), List.of());
    }

    private static SchemaDocument docOf(Constraints constraints, NodeLabel... labels) {
        return com.neo4j.skemadok.testing.CurrentModelFixtures.documentWith(
                com.neo4j.skemadok.testing.CurrentModelFixtures.labels(labels),
                RelationshipTypes.empty(), constraints, List.of(), List.of());
    }

    private static SeedPlan.NodeCreate bucket(List<String> labels, long count, long seedIdStart,
                                              Map<String, Long> rangeStartByLabel) {
        return new SeedPlan.NodeCreate(labels, count, seedIdStart, rangeStartByLabel);
    }

    private static SeedPlan manualPlan(List<SeedPlan.NodeCreate> buckets,
                                       List<SeedPlan.TagApply> tags,
                                       Map<String, List<NodeIdRange>> labelRanges) {
        return new SeedPlan(List.copyOf(buckets), List.copyOf(tags), List.of(),
                Map.copyOf(labelRanges), List.of(), List.of(), List.of());
    }

    /**
     * Reads rows through Parquet's local input file rather than Hadoop's
     * {@code FileSystem}. The latter calls {@code UserGroupInformation.getCurrentUser()},
     * which uses {@code Subject.getSubject} and therefore fails on JDK 24 and later.
     */
    private static List<Row> readRows(Path file) throws IOException {
        var rows = new ArrayList<Row>();
        try (var reader = ParquetFileReader.open(new LocalInputFile(file))) {
            var schema = reader.getFooter().getFileMetaData().getSchema();
            var columnIO = new ColumnIOFactory().getColumnIO(schema);
            var converter = new GroupRecordConverter(schema);
            PageReadStore pages;
            while ((pages = reader.readNextRowGroup()) != null) {
                var recordReader = columnIO.getRecordReader(pages, converter);
                for (long i = 0; i < pages.getRowCount(); i++) {
                    var group = recordReader.read();
                    rows.add(new Row(group.getLong(":ID", 0), group.getString(":LABEL", 0), group));
                }
            }
        }
        return rows;
    }

    private static Map<Long, String> labelsById(List<Row> rows) {
        return rows.stream().collect(Collectors.toMap(Row::id, Row::labels));
    }

    private static List<String> stringColumn(List<Row> rows, String column) {
        return rows.stream().map(row -> row.group().getString(column, 0)).toList();
    }

    private static Set<String> distinctStrings(List<Row> rows, String column) {
        return rows.stream().map(row -> row.group().getString(column, 0)).collect(Collectors.toSet());
    }

    private static Set<String> fieldNames(Group group) {
        return group.getType().getFields().stream().map(Type::getName).collect(Collectors.toSet());
    }

    @Test
    void duplicatePropertyNameUsesTheRootDefinitionInBothColumnsAndIndices(@TempDir java.nio.file.Path dir)
            throws IOException {
        var personCode = prop("code", "String", 6L);
        var person = label("Person", 6, LabelRole.ENTITY, personCode);
        var employeeCode = prop("code", "Long", 2L);
        var badge = prop("badge", "String", 3L);
        var employee = hierarchy("Employee", 3, "Person", employeeCode, badge);
        var doc = docOf(person, employee);
        var plan = CurrentModelFixtures.seedPlan(doc);

        new NodeParquetWriter(doc, plan).writeAll(dir);

        var employeeRows = readRows(dir.resolve("Employee.parquet"));
        var plainRows = readRows(dir.resolve("Person.parquet"));

        assertEquals(List.of("Person;Employee"),
                employeeRows.stream().map(Row::labels).distinct().toList());
        assertEquals(List.of("Person"), plainRows.stream().map(Row::labels).distinct().toList());

        var fields = fieldNames(employeeRows.getFirst().group());
        assertTrue(fields.contains("code:STRING"), "root String definition must win: " + fields);
        assertFalse(fields.contains("code:LONG"), "child Long definition must not be used: " + fields);

        assertEquals(List.of("value_0", "value_1", "value_2"), stringColumn(employeeRows, "code:STRING"));
        assertEquals(List.of("value_3", "value_4", "value_5"), stringColumn(plainRows, "code:STRING"),
                "the owning label's continuous index must survive the bucket split");
        assertEquals(List.of("value_0", "value_1", "value_2"), stringColumn(employeeRows, "badge:STRING"));

        var allCodes = new HashSet<>(stringColumn(employeeRows, "code:STRING"));
        allCodes.addAll(stringColumn(plainRows, "code:STRING"));
        assertEquals(6, allCodes.size(), "the root property's exact count must be reproduced across buckets");
    }

    @Test
    void tagIntervalsApplyFromStartInclusivelyAndStopBeforeTheEnd(@TempDir java.nio.file.Path dir)
            throws IOException {
        var doc = docOf(label("Person", 10, LabelRole.ENTITY), label("Company", 5, LabelRole.ENTITY));
        var personBucket = bucket(List.of("Person"), 10, 0, Map.of("Person", 0L));
        var companyBucket = bucket(List.of("Company"), 5, 10, Map.of("Company", 10L));
        var tag = new SeedPlan.TagApply("VIP",
                Map.of("Person", 3L, "Company", 2L),
                Map.of("Person", 0L, "Company", 10L));
        var plan = manualPlan(List.of(personBucket, companyBucket), List.of(tag), Map.of(
                "Person", List.of(new NodeIdRange(0, 10)),
                "Company", List.of(new NodeIdRange(10, 15)),
                "VIP", List.of(new NodeIdRange(0, 3), new NodeIdRange(10, 12))));

        new NodeParquetWriter(doc, plan).writeAll(dir);

        var byId = labelsById(readRows(dir.resolve("Person.parquet")));
        byId.putAll(labelsById(readRows(dir.resolve("Company.parquet"))));

        assertEquals("Person;VIP", byId.get(0L));
        assertEquals("Person;VIP", byId.get(2L));
        assertEquals("Person", byId.get(3L), "the end of a half-open interval must not be tagged");
        assertEquals("Person", byId.get(9L));
        assertEquals("Company;VIP", byId.get(10L), "a second host's interval starts at its own range start");
        assertEquals("Company;VIP", byId.get(11L));
        assertEquals("Company", byId.get(12L));

        assertEquals(5L, byId.values().stream().filter(l -> l.endsWith(";VIP")).count(),
                "tagged rows must equal the summed host counts");
    }

    @Test
    void overlappingAndRepeatedTagsAreDeduplicatedInDeterministicOrder(@TempDir java.nio.file.Path dir)
            throws IOException {
        var doc = docOf(label("Person", 6, LabelRole.ENTITY));
        var personBucket = bucket(List.of("Person"), 6, 0, Map.of("Person", 0L));
        var admin = new SeedPlan.TagApply("Admin",
                Map.of("Person", 4L), Map.of("Person", 0L));
        var vip = new SeedPlan.TagApply("VIP",
                Map.of("Person", 3L), Map.of("Person", 2L));
        var repeatedVip = new SeedPlan.TagApply("VIP",
                Map.of("Person", 2L), Map.of("Person", 0L));
        var empty = new SeedPlan.TagApply("Empty",
                Map.of("Person", 0L), Map.of("Person", 0L));
        var outside = new SeedPlan.TagApply("Outside",
                Map.of("Person", 10L), Map.of("Person", 100L));
        var plan = manualPlan(List.of(personBucket), List.of(admin, vip, repeatedVip, empty, outside), Map.of(
                "Person", List.of(new NodeIdRange(0, 6)),
                "Admin", List.of(new NodeIdRange(0, 4)),
                "VIP", List.of(new NodeIdRange(2, 5), new NodeIdRange(0, 2)),
                "Empty", List.of(),
                "Outside", List.of(new NodeIdRange(100, 110))));

        new NodeParquetWriter(doc, plan).writeAll(dir);

        var byId = labelsById(readRows(dir.resolve("Person.parquet")));

        assertEquals("Person;Admin;VIP", byId.get(0L),
                "overlapping tags must all appear, once each, in name order");
        assertEquals("Person;Admin;VIP", byId.get(3L));
        assertEquals("Person;VIP", byId.get(4L));
        assertEquals("Person", byId.get(5L), "zero-count and out-of-bucket tag intervals must not apply");
    }

    @Test
    void nestedHierarchyBucketsKeepTheirLabelsAndMatchThePlannedTagRanges(@TempDir java.nio.file.Path dir)
            throws IOException {
        var person = label("Person", 10, LabelRole.ENTITY);
        var employee = hierarchy("Employee", 6, "Person");
        var manager = hierarchy("Manager", 2, "Employee");
        var vip = tag("VIP", 5, List.of("Person"));
        var doc = docOf(person, employee, manager, vip);
        var plan = CurrentModelFixtures.seedPlan(doc);

        var written = new NodeParquetWriter(doc, plan).writeAll(dir);

        var expectedTagged = plan.labelRanges().get("VIP").stream()
                .flatMap(range -> LongStream.range(range.startInclusive(), range.endExclusive()).boxed())
                .collect(Collectors.toSet());
        assertEquals(5, expectedTagged.size());

        var seenTagged = new HashSet<Long>();
        var rowsByPrimaryLabel = new HashMap<String, List<Row>>();
        for (var file : written) {
            var primaryLabel = file.path().getFileName().toString().replace(".parquet", "");
            var bucket = plan.nodeCreates().stream()
                    .filter(b -> b.labels().getLast().equals(primaryLabel))
                    .findFirst().orElseThrow();
            var baseLabels = String.join(";", bucket.labels());
            var rows = readRows(file.path());
            rowsByPrimaryLabel.put(primaryLabel, rows);
            for (var row : rows) {
                boolean tagged = expectedTagged.contains(row.id());
                assertEquals(baseLabels + (tagged ? ";VIP" : ""), row.labels(),
                        "base and hierarchy labels must remain present at __seedId " + row.id());
                if (tagged) {
                    seenTagged.add(row.id());
                }
            }
        }

        assertEquals(expectedTagged, seenTagged,
                "the sum of tagged rows must equal the planner's tag ranges");
        assertEquals(List.of("Person;Employee;Manager;VIP"),
                rowsByPrimaryLabel.get("Manager").stream()
                        .map(Row::labels).distinct().toList(),
                "a nested hierarchy bucket keeps every ancestor label when tagged");
        assertEquals(List.of("Person;Employee"),
                rowsByPrimaryLabel.get("Employee").stream()
                        .filter(row -> !expectedTagged.contains(row.id()))
                        .map(Row::labels).distinct().toList());
    }

    @Test
    void zeroCountBucketWritesAnEmptyFileAndAnEmptyPlanWritesNoFiles(@TempDir java.nio.file.Path dir)
            throws IOException {
        var doc = docOf(label("Empty", 0, LabelRole.ENTITY));
        var bucket = bucket(List.of("Empty"), 0, 0, Map.of("Empty", 0L));
        var zeroPlan = manualPlan(List.of(bucket), List.of(),
                Map.of("Empty", List.of(new NodeIdRange(0, 0))));

        var written = new NodeParquetWriter(doc, zeroPlan).writeAll(dir);

        assertEquals(1, written.size(), "one output file per existing bucket, even when it has no rows");
        assertEquals(0, written.getFirst().rowCount());
        assertTrue(Files.exists(written.getFirst().path()));
        assertTrue(readRows(written.getFirst().path()).isEmpty());

        var emptyPlanDir = Files.createDirectory(dir.resolve("empty-plan"));
        var noFiles = new NodeParquetWriter(doc, manualPlan(List.of(), List.of(), Map.of()))
                .writeAll(emptyPlanDir);

        assertTrue(noFiles.isEmpty());
        try (var entries = Files.list(emptyPlanDir)) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    void generatedValuesMatchTheSharedPlanForEveryCountMode(@TempDir java.nio.file.Path dir)
            throws IOException {
        var region = prop("region", "String", 2L);
        var channel = prop("channel", "String", 4L);
        var normal = prop("normal", "String", 3L);
        var capped = prop("capped", "String", 1000L, true);
        var legacy = prop("legacy", "String", null);
        var listing = label("Listing", 6, LabelRole.ENTITY, region, channel, normal, capped, legacy);
        var constraint = com.neo4j.skemadok.testing.CurrentModelFixtures
                .compositeConstraint("c", "Listing", "region", "channel");
        var doc = docOf(com.neo4j.skemadok.testing.CurrentModelFixtures.constraints(constraint), listing);
        var plan = CurrentModelFixtures.seedPlan(doc);
        var plans = GenerationPlans.forLabel(listing, 6, doc.constraints());
        var generator = new PlaceholderValueGenerator();

        new NodeParquetWriter(doc, plan).writeAll(dir);

        var rows = readRows(dir.resolve("Listing.parquet"));
        assertEquals(6, rows.size());

        for (var row : rows) {
            for (var property : listing.properties().values()) {
                var expected = generator.generate("Listing", property, row.id(),
                        plans.modeOf(property.name()));
                var column = property.name() + ":STRING";
                assertEquals(String.valueOf(expected), row.group().getString(column, 0),
                        "row " + row.id() + " property " + property.name());
            }
        }

        assertEquals(2, distinctStrings(rows, "region:STRING").size(),
                "the six-row regression must reproduce both composite member counts");
        assertEquals(4, distinctStrings(rows, "channel:STRING").size());
        assertEquals(6, rows.stream()
                .map(row -> row.group().getString("region:STRING", 0)
                        + "/" + row.group().getString("channel:STRING", 0))
                .distinct().count());
        assertEquals(3, distinctStrings(rows, "normal:STRING").size());
        assertEquals(6, distinctStrings(rows, "capped:STRING").size(),
                "a capped count must keep one value per node");
        assertEquals(6, distinctStrings(rows, "legacy:STRING").size(),
                "a legacy schema without counts must keep one value per node");
        assertTrue(Files.size(dir.resolve("Listing.parquet")) > 0);
    }

    @Test
    void regionChannelFixtureGivesSixUniqueTuplesAndExactCountsAcrossBothBuckets(
            @TempDir Path dir) throws IOException {
        var person = label("Person", 6, LabelRole.ENTITY,
                prop("region", "String", 2L), prop("channel", "String", 4L));
        var employee = hierarchy("Employee", 3, "Person");
        var constraint = com.neo4j.skemadok.testing.CurrentModelFixtures
                .compositeConstraint("person_region_channel", "Person", "region", "channel");
        var doc = docOf(com.neo4j.skemadok.testing.CurrentModelFixtures.constraints(constraint),
                person, employee);
        var plan = CurrentModelFixtures.seedPlan(doc);

        new NodeParquetWriter(doc, plan).writeAll(dir);

        var rows = new ArrayList<Row>();
        rows.addAll(readRows(dir.resolve("Person.parquet")));
        rows.addAll(readRows(dir.resolve("Employee.parquet")));

        assertEquals(6, rows.size());
        assertEquals(2, distinctStrings(rows, "region:STRING").size(),
                "region must realise its exact count of two");
        assertEquals(4, distinctStrings(rows, "channel:STRING").size(),
                "channel must realise its exact count of four");
        assertEquals(6, rows.stream()
                .map(row -> row.group().getString("region:STRING", 0)
                        + "/" + row.group().getString("channel:STRING", 0))
                .distinct().count(), "both buckets together must give six unique tuples");
        assertEquals(List.of("Person;Employee"), readRows(dir.resolve("Employee.parquet")).stream()
                .map(Row::labels).distinct().toList());
    }

    @Test
    void g01MigratedPersonFixtureGivesSixUniqueSourceExternalTuplesAcrossBothBuckets(
            @TempDir Path dir) throws IOException {
        var doc = com.neo4j.skemadok.testing.CurrentModelFixtures.migratedDocument();
        var plan = CurrentModelFixtures.seedPlan(doc);

        new NodeParquetWriter(doc, plan).writeAll(dir);

        var personRows = readRows(dir.resolve("Person.parquet"));
        var employeeRows = readRows(dir.resolve("Employee.parquet"));
        var rows = new ArrayList<Row>();
        rows.addAll(personRows);
        rows.addAll(employeeRows);

        assertEquals(6, rows.size());
        assertEquals(4, personRows.size(), "the plain Person bucket must hold the remaining four rows");
        assertEquals(2, employeeRows.size(), "the Employee bucket must hold two rows");
        assertEquals(2, distinctStrings(rows, "source:STRING").size(),
                "source must realise its exact count of two");
        assertEquals(4, distinctStrings(rows, "external:STRING").size(),
                "external must realise its exact count of four");
        assertEquals(6, rows.stream()
                .map(row -> row.group().getString("source:STRING", 0)
                        + "/" + row.group().getString("external:STRING", 0))
                .distinct().count(), "both buckets together must give six unique tuples");
        assertEquals(List.of("Person;Employee;VIP"), employeeRows.stream()
                .map(Row::labels).distinct().toList());
    }

    private record Row(long id, String labels, Group group) {
    }
}
