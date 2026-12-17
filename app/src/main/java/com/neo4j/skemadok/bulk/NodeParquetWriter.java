package com.neo4j.skemadok.bulk;

import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.generation.GenerationPlans;
import com.neo4j.skemadok.generation.NodePropertyPlan;
import com.neo4j.skemadok.generation.PlaceholderValueGenerator;
import com.neo4j.skemadok.generation.PropertyValueGenerator;
import com.neo4j.skemadok.generation.SeedPlan;
import org.apache.parquet.example.data.simple.SimpleGroupFactory;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.example.ExampleParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.io.api.Binary;
import org.apache.parquet.schema.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/**
 * Writes one Parquet file per {@link SeedPlan.NodeCreate} bucket into the nodes output directory.
 *
 * The Parquet schema uses the neo4j-admin import column names: {@code :ID} (INT64), {@code :LABEL}
 * (UTF-8 string) and {@code name:TYPE} property columns. A HIERARCHY chain writes every ancestor label
 * into the single {@code :LABEL} column, joined by semicolons.
 *
 * Property resolution and value generation use the shared {@link NodePropertyPlan}, so this writer
 * matches the live seeder executor. A TAG label applies from the plan half-open
 * {@code __seedId} intervals. The writer resolves each bucket once and sweeps it in seed-ID order,
 * so cost stays linear in the bucket size.
 */
class NodeParquetWriter {

    private static final Logger log = LoggerFactory.getLogger(NodeParquetWriter.class);

    private final Map<String, NodeLabel> labelIndex;
    private final SeedPlan plan;
    private final Constraints constraints;
    private final PropertyValueGenerator generator;

    NodeParquetWriter(SchemaDocument schema, SeedPlan plan) {
        this.plan = plan;
        this.constraints = schema.constraints();
        this.generator = new PlaceholderValueGenerator();
        this.labelIndex = new HashMap<>();
        for (var label : schema.nodeLabels()) {
            labelIndex.put(label.name(), label);
        }
    }

    private static MessageType buildSchema(List<PropertyColumn> propColumns) {
        var fields = new ArrayList<Type>();
        fields.add(Types.primitive(PrimitiveType.PrimitiveTypeName.INT64, Type.Repetition.REQUIRED)
                .named(":ID"));
        fields.add(Types.primitive(PrimitiveType.PrimitiveTypeName.BINARY, Type.Repetition.REQUIRED)
                .as(LogicalTypeAnnotation.stringType())
                .named(":LABEL"));
        for (var col : propColumns) {
            fields.add(ParquetTypeMapper.optionalPropertyField(col.columnName(), col.property().statistics().types()));
        }
        return new MessageType("schema", fields);
    }

    private static String labelString(String baseLabels, List<String> tags) {
        if (tags.isEmpty()) {
            return baseLabels;
        }
        return baseLabels + ";" + String.join(";", tags);
    }

    /**
     * Resolves the tag intervals that intersect {@code bucket} once per bucket: every
     * {@link SeedPlan.TagApply} host slice is clipped to the bucket's seed-ID range. The result
     * is sorted by start so {@link TagSweep} can advance monotonically with the rows.
     */
    private static List<TagInterval> tagIntervals(SeedPlan plan, SeedPlan.NodeCreate bucket) {
        var bucketStart = bucket.seedIdStart();
        var bucketEnd = bucketStart + bucket.count();
        var intervals = new ArrayList<TagInterval>();
        for (var tag : plan.tagApplies()) {
            for (var host : tag.hostCounts().entrySet()) {
                var count = host.getValue();
                var hostStart = tag.hostRangeStart().get(host.getKey());
                if (count == null || count <= 0 || hostStart == null) {
                    continue;
                }
                var from = Math.max(hostStart, bucketStart);
                var to = Math.min(hostStart + count, bucketEnd);
                if (from < to) {
                    intervals.add(new TagInterval(from, to, tag.tagLabel()));
                }
            }
        }
        intervals.sort(Comparator.comparingLong(TagInterval::start).thenComparing(TagInterval::tag));
        return intervals;
    }

    List<ExportResult.WrittenFile> writeAll(Path nodesDir) throws IOException {
        var written = new ArrayList<ExportResult.WrittenFile>();
        for (var bucket : plan.nodeCreates()) {
            written.add(writeBucket(bucket, nodesDir));
        }
        return written;
    }

    private ExportResult.WrittenFile writeBucket(SeedPlan.NodeCreate bucket, Path nodesDir) throws IOException {
        var primaryLabel = bucket.labels().getLast();
        var outputPath = nodesDir.resolve(primaryLabel + ".parquet");
        log.info("Writing {} node rows → {}", String.format("%,d", bucket.count()), outputPath.getFileName());

        var propertyPlan = NodePropertyPlan.forBucket(bucket.labels(), labelIndex);
        var propColumns = propertyColumns(propertyPlan);
        var schema = buildSchema(propColumns);
        var baseLabels = String.join(";", bucket.labels());
        var plansByLabel = new HashMap<String, GenerationPlans>();
        for (var entry : propertyPlan.entries()) {
            plansByLabel.computeIfAbsent(entry.owningLabel(), k -> GenerationPlans.forLabel(
                    labelIndex.get(k), plan.totalForLabel(k), constraints));
        }
        var tags = new TagSweep(tagIntervals(plan, bucket));

        try (var writer = ExampleParquetWriter.builder(new LocalOutputFile(outputPath))
                .withType(schema)
                .withCompressionCodec(CompressionCodecName.UNCOMPRESSED)
                .withWriteMode(ParquetFileWriter.Mode.OVERWRITE)
                .build()) {

            var factory = new SimpleGroupFactory(schema);
            for (long row = 0; row < bucket.count(); row++) {
                var seedId = bucket.seedIdStart() + row;
                var group = factory.newGroup();
                group.add(":ID", seedId);
                group.add(":LABEL", Binary.fromString(labelString(baseLabels, tags.at(seedId))));
                for (var col : propColumns) {
                    var index = bucket.indexForLabel(col.owningLabel(), row);
                    var value = generator.generate(col.owningLabel(), col.property(), index,
                            plansByLabel.get(col.owningLabel()).modeOf(col.property().name()));
                    ParquetTypeMapper.addValue(group, col.columnName(), value);
                }
                writer.write(group);
            }
        }
        return new ExportResult.WrittenFile(outputPath, bucket.count());
    }

    /**
     * Maps the shared property plan onto Parquet columns. Column naming stays here because it
     * encodes the neo4j-admin header convention, not the seeding domain.
     */
    private static List<PropertyColumn> propertyColumns(NodePropertyPlan propertyPlan) {
        return propertyPlan.entries().stream()
                .map(entry -> new PropertyColumn(entry.owningLabel(), entry.property()))
                .toList();
    }

    /**
     * A resolved property column: the property definition and the label that owns it in this
     * bucket (determines the per-label index for value generation).
     */
    private record PropertyColumn(String owningLabel, Property property) {
        String columnName() {
            return property.name() + ":" + ParquetTypeMapper.neo4jTypeSuffix(property.statistics().types());
        }
    }

    /**
     * One tag's half-open seed-ID slice, clipped to the bucket being exported.
     */
    private record TagInterval(long start, long end, String tag) {
    }

    /**
     * Sweeps sorted tag intervals alongside increasing seed IDs. It adds an interval at its start and
     * removes it at its exclusive end, so each row pays only for the tags that cover it. Active tags live
     * in a {@link TreeMap}, which deduplicates repeated intervals and fixes the label order.
     */
    private static final class TagSweep {

        private final List<TagInterval> intervals;
        private final TreeMap<Long, List<String>> intervalsByEnd = new TreeMap<>();
        private final TreeMap<String, Integer> activeCounts = new TreeMap<>();
        private int next;

        private TagSweep(List<TagInterval> intervals) {
            this.intervals = intervals;
        }

        private List<String> at(long seedId) {
            while (next < intervals.size() && intervals.get(next).start() <= seedId) {
                var interval = intervals.get(next++);
                intervalsByEnd.computeIfAbsent(interval.end(), ignored -> new ArrayList<>())
                        .add(interval.tag());
                activeCounts.merge(interval.tag(), 1, Integer::sum);
            }
            while (!intervalsByEnd.isEmpty() && intervalsByEnd.firstKey() <= seedId) {
                for (var tag : intervalsByEnd.pollFirstEntry().getValue()) {
                    activeCounts.computeIfPresent(tag, (ignored, count) -> count <= 1 ? null : count - 1);
                }
            }
            return List.copyOf(activeCounts.keySet());
        }
    }
}
