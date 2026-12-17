package com.neo4j.skemadok.bulk;

import com.neo4j.skemadok.generation.NodeIdRange;
import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.Properties;
import org.apache.parquet.column.page.PageReadStore;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.convert.GroupRecordConverter;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.ColumnIOFactory;
import org.apache.parquet.io.LocalInputFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * G03 boundary evidence at the relationship Parquet writer's endpoint sampling.
 *
 * <p>The test runs the writer's real sampling path and reads the endpoint columns back
 * through Parquet's local input file. Single-ID ranges and a fixed seed keep the inclusion
 * and exclusion assertions deterministic.
 */
class RelationshipParquetWriterTest {

    private static final Set<Long> SEPARATED_STARTS = Set.of(10L, 11L, 12L, 20L, 21L, 22L);

    @Test
    void g03EndpointSamplingSkipsEmptyRangesExclusiveEndsAndGaps(@TempDir Path dir)
            throws IOException {
        var plan = relPlan(200, Map.of(
                "Person", List.of(new NodeIdRange(10, 13), new NodeIdRange(13, 13),
                        new NodeIdRange(20, 23)),
                "Company", List.of(new NodeIdRange(50, 51))));

        var written = new RelationshipParquetWriter(document(), plan, SeedOptions.defaults())
                .writeAll(dir);

        var rows = readRows(written.getFirst().path());
        assertEquals(200, rows.size());
        assertEquals(SEPARATED_STARTS, rows.stream().map(Row::start).collect(Collectors.toSet()));
        for (var row : rows) {
            assertTrue(SEPARATED_STARTS.contains(row.start()),
                    "start " + row.start() + " is outside the intended union");
            assertEquals(50L, row.end());
        }
    }

    @Test
    void g03SingleIdEndpointRangesProduceExactlyThoseIds(@TempDir Path dir) throws IOException {
        var plan = relPlan(60, Map.of(
                "Person", List.of(new NodeIdRange(5, 6), new NodeIdRange(9, 10)),
                "Company", List.of(new NodeIdRange(42, 43))));

        var written = new RelationshipParquetWriter(document(), plan, SeedOptions.defaults())
                .writeAll(dir);

        var rows = readRows(written.getFirst().path());
        assertEquals(60, rows.size());
        assertEquals(Set.of(5L, 9L), rows.stream().map(Row::start).collect(Collectors.toSet()));
        assertTrue(rows.stream().allMatch(row -> row.end() == 42L));
    }

    @Test
    void g03RelationshipUniquenessResolvesOncePerFileAndStillMarksTheConstrainedProperty(
            @TempDir Path dir) throws IOException {
        var order = com.neo4j.skemadok.testing.CurrentModelFixtures
                .exactProperty("order", "String", true, 2);
        var region = com.neo4j.skemadok.testing.CurrentModelFixtures
                .exactProperty("region", "String", true, 2);
        var knows = com.neo4j.skemadok.testing.CurrentModelFixtures.relationship(
                "KNOWS", 6, Properties.of(List.of(order, region)),
                com.neo4j.skemadok.testing.CurrentModelFixtures.connection(
                        List.of("Person"), List.of("Company"), 6));
        var document = com.neo4j.skemadok.testing.CurrentModelFixtures.documentWith(
                com.neo4j.skemadok.testing.CurrentModelFixtures.labels(
                        com.neo4j.skemadok.testing.CurrentModelFixtures.entity("Person", 6),
                        com.neo4j.skemadok.testing.CurrentModelFixtures.entity("Company", 2)),
                com.neo4j.skemadok.testing.CurrentModelFixtures.types(knows),
                com.neo4j.skemadok.testing.CurrentModelFixtures.constraints(
                        com.neo4j.skemadok.testing.CurrentModelFixtures.relationshipConstraint(
                                "knows_order", "RELATIONSHIP_PROPERTY_UNIQUENESS",
                                "KNOWS", "order")),
                List.of(), List.of());
        var plan = relPlan(6, Map.of(
                "Person", List.of(new NodeIdRange(0, 6)),
                "Company", List.of(new NodeIdRange(6, 8))));

        var written = new RelationshipParquetWriter(document, plan, SeedOptions.defaults())
                .writeAll(dir);

        var rows = readRows(written.getFirst().path());
        assertEquals(6, distinctCount(rows, "order:STRING"),
                "the constrained relationship property stays unique");
        assertEquals(2, distinctCount(rows, "region:STRING"),
                "an unconstrained property keeps its exact count");
    }

    @Test
    void parameterisedInstanceUsesItsCompositeConstraintForEveryMember(@TempDir Path dir)
            throws IOException {
        var order = com.neo4j.skemadok.testing.CurrentModelFixtures
                .exactProperty("order", "String", true, 2);
        var region = com.neo4j.skemadok.testing.CurrentModelFixtures
                .exactProperty("region", "String", true, 2);
        var note = com.neo4j.skemadok.testing.CurrentModelFixtures
                .exactProperty("note", "String", true, 2);
        var instances = List.of("PROMOTED_2024_Q1", "PROMOTED_2024_Q2");
        var promoted = com.neo4j.skemadok.testing.CurrentModelFixtures
                .parameterised("PROMOTED", 12, instances, instances,
                        com.neo4j.skemadok.testing.CurrentModelFixtures.connection(
                                List.of("Person"), List.of("Company"), 12))
                .withProperties(Properties.of(List.of(order, region, note)));
        var document = com.neo4j.skemadok.testing.CurrentModelFixtures.documentWith(
                com.neo4j.skemadok.testing.CurrentModelFixtures.labels(
                        com.neo4j.skemadok.testing.CurrentModelFixtures.entity("Person", 6),
                        com.neo4j.skemadok.testing.CurrentModelFixtures.entity("Company", 2)),
                com.neo4j.skemadok.testing.CurrentModelFixtures.types(promoted),
                com.neo4j.skemadok.testing.CurrentModelFixtures.constraints(
                        com.neo4j.skemadok.testing.CurrentModelFixtures.relationshipConstraint(
                                "promoted_order_region", "RELATIONSHIP_PROPERTY_UNIQUENESS",
                                "PROMOTED_2024_Q1", "order", "region")),
                List.of(), List.of());
        var plan = relPlan(List.of(
                        new SeedPlan.RelPlan("PROMOTED_2024_Q1", "Person", "Company", 6),
                        new SeedPlan.RelPlan("PROMOTED_2024_Q2", "Person", "Company", 6)),
                Map.of("Person", List.of(new NodeIdRange(0, 6)),
                        "Company", List.of(new NodeIdRange(6, 8))));

        new RelationshipParquetWriter(document, plan, SeedOptions.defaults()).writeAll(dir);

        var constrained = readRows(dir.resolve("PROMOTED_2024_Q1.parquet"));
        var fallback = readRows(dir.resolve("PROMOTED_2024_Q2.parquet"));
        assertEquals(6, constrained.size());
        assertEquals(6, distinctCount(constrained, "order:STRING"),
                "every constrained composite member must stay unique");
        assertEquals(6, distinctCount(constrained, "region:STRING"),
                "every constrained composite member must stay unique");
        assertEquals(2, distinctCount(constrained, "note:STRING"),
                "an unconstrained property keeps its exact count");

        assertEquals(6, fallback.size());
        assertEquals(2, distinctCount(fallback, "order:STRING"),
                "an unconstrained instance falls back to its exact count");
        assertEquals(2, distinctCount(fallback, "region:STRING"),
                "an unconstrained instance falls back to its exact count");
        assertEquals(2, distinctCount(fallback, "note:STRING"));
    }

    private static long distinctCount(List<Row> rows, String column) {
        return rows.stream()
                .map(row -> row.group().getString(column, 0))
                .distinct().count();
    }

    private static SeedPlan relPlan(long target, Map<String, List<NodeIdRange>> labelRanges) {
        return relPlan(List.of(new SeedPlan.RelPlan("KNOWS", "Person", "Company", target)),
                labelRanges);
    }

    private static SeedPlan relPlan(List<SeedPlan.RelPlan> rels,
                                    Map<String, List<NodeIdRange>> labelRanges) {
        return new SeedPlan(List.of(), List.of(), rels, labelRanges, List.of(), List.of(), List.of());
    }

    private static com.neo4j.skemadok.model.SchemaDocument document() {
        return com.neo4j.skemadok.testing.CurrentModelFixtures.documentWith(
                com.neo4j.skemadok.testing.CurrentModelFixtures.labels(
                        com.neo4j.skemadok.testing.CurrentModelFixtures.entity("Person", 6),
                        com.neo4j.skemadok.testing.CurrentModelFixtures.entity("Company", 2)),
                com.neo4j.skemadok.testing.CurrentModelFixtures.types(
                        com.neo4j.skemadok.testing.CurrentModelFixtures.relationship(
                                "KNOWS", 6,
                                com.neo4j.skemadok.testing.CurrentModelFixtures.connection(
                                        List.of("Person"), List.of("Company"), 6))),
                Constraints.empty(), List.of(), List.of());
    }

    /**
     * Reads the endpoint columns through {@link LocalInputFile} so the test does not depend
     * on Hadoop's {@code FileSystem} or the JDK's {@code Subject} implementation.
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
                    rows.add(new Row(group.getLong(":START_ID", 0),
                            group.getLong(":END_ID", 0), group));
                }
            }
        }
        return rows;
    }

    private record Row(long start, long end, Group group) {
    }
}
