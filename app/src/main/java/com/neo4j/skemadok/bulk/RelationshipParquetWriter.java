package com.neo4j.skemadok.bulk;

import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.generation.GenerationPlans;
import com.neo4j.skemadok.generation.NodeIdRange;
import com.neo4j.skemadok.generation.PlaceholderValueGenerator;
import com.neo4j.skemadok.generation.PropertyValueGenerator;
import com.neo4j.skemadok.generation.SeedOptions;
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
 * Writes one Parquet file per {@link SeedPlan.RelPlan} entry into the relationships output directory.
 *
 * Relationship endpoint IDs come from the start and end label ranges in {@link SeedPlan#labelRanges()}.
 * They use the same ID space as the node files, so foreign keys resolve after import. A parameterised
 * instance resolves its properties from the base relationship type.
 */
class RelationshipParquetWriter {

    private static final Logger log = LoggerFactory.getLogger(RelationshipParquetWriter.class);

    private final SeedPlan plan;
    private final Map<String, RelationshipType> relTypeIndex;
    private final Constraints constraints;
    private final PropertyValueGenerator generator;
    private final Random random;

    RelationshipParquetWriter(SchemaDocument schema, SeedPlan plan, SeedOptions options) {
        this.plan = plan;
        this.constraints = schema.constraints();
        this.generator = new PlaceholderValueGenerator();
        this.random = new Random(options.randomSeed());
        this.relTypeIndex = buildRelTypeIndex(schema.relationshipTypes().values());
    }

    /**
     * Indexes relationship types by canonical name and by each parameterised instance name. This lets a
     * {@link SeedPlan.RelPlan} for an instance find the base type properties.
     */
    private static Map<String, RelationshipType> buildRelTypeIndex(List<RelationshipType> relTypes) {
        var index = new HashMap<String, RelationshipType>();
        for (var type : relTypes) {
            index.put(type.name(), type);
            if (type.parameterised()) {
                for (var instance : type.pattern().instances()) {
                    index.put(instance, type);
                }
            }
        }
        return index;
    }

    private static MessageType buildSchema(String relType, List<Property> properties) {
        var fields = new ArrayList<Type>();
        fields.add(Types.primitive(PrimitiveType.PrimitiveTypeName.INT64, Type.Repetition.REQUIRED)
                .named(":START_ID"));
        fields.add(Types.primitive(PrimitiveType.PrimitiveTypeName.INT64, Type.Repetition.REQUIRED)
                .named(":END_ID"));
        fields.add(Types.primitive(PrimitiveType.PrimitiveTypeName.BINARY, Type.Repetition.REQUIRED)
                .as(LogicalTypeAnnotation.stringType())
                .named(":TYPE"));
        for (var prop : properties) {
            var columnName = prop.name() + ":" + ParquetTypeMapper.neo4jTypeSuffix(prop.statistics().types());
            fields.add(ParquetTypeMapper.optionalPropertyField(columnName, prop.statistics().types()));
        }
        return new MessageType("schema", fields);
    }

    List<ExportResult.WrittenFile> writeAll(Path relsDir) throws IOException {
        // Group by rel type: the same type can appear in multiple RelPlan entries with different start/end labels (e.g. OWNED_BY from both Application and CloudAccount). All entries for the same type go into one file — neo4j-admin handles mixed connectivity.
        var byType = new java.util.LinkedHashMap<String, List<SeedPlan.RelPlan>>();
        for (var relPlan : plan.rels()) {
            byType.computeIfAbsent(relPlan.relType(), k -> new ArrayList<>()).add(relPlan);
        }

        var written = new ArrayList<ExportResult.WrittenFile>();
        for (var entry : byType.entrySet()) {
            written.add(writeRelFile(entry.getKey(), entry.getValue(), relsDir));
        }
        return written;
    }

    private ExportResult.WrittenFile writeRelFile(String relType, List<SeedPlan.RelPlan> plans, Path relsDir)
            throws IOException {
        var outputPath = relsDir.resolve(relType + ".parquet");
        long totalRows = plans.stream().mapToLong(SeedPlan.RelPlan::target).sum();
        log.info("Writing {} relationship rows → {}", String.format("%,d", totalRows), outputPath.getFileName());

        var relTypeInfo = relTypeIndex.get(relType);
        var properties = relTypeInfo != null ? relTypeInfo.properties().values() : List.<Property>of();
        var schema = buildSchema(relType, properties);
        var generationPlan = GenerationPlans.forRelationship(relTypeInfo, relType, constraints);

        try (var writer = ExampleParquetWriter.builder(new LocalOutputFile(outputPath))
                .withType(schema)
                .withCompressionCodec(CompressionCodecName.UNCOMPRESSED)
                .withWriteMode(ParquetFileWriter.Mode.OVERWRITE)
                .build()) {

            var factory = new SimpleGroupFactory(schema);
            long globalRow = 0;
            for (var relPlan : plans) {
                var startRanges = plan.labelRanges().get(relPlan.startLabel());
                var endRanges = plan.labelRanges().get(relPlan.endLabel());
                for (long row = 0; row < relPlan.target(); row++, globalRow++) {
                    var group = factory.newGroup();
                    group.add(":START_ID", pickRandomId(startRanges));
                    group.add(":END_ID", pickRandomId(endRanges));
                    group.add(":TYPE", Binary.fromString(relType));
                    for (var prop : properties) {
                        var columnName = prop.name() + ":" + ParquetTypeMapper.neo4jTypeSuffix(prop.statistics().types());
                        var mode = generationPlan.modeOf(prop.name());
                        var value = generator.generate(relType, prop, globalRow, mode);
                        ParquetTypeMapper.addValue(group, columnName, value);
                    }
                    writer.write(group);
                }
            }
        }
        return new ExportResult.WrittenFile(outputPath, totalRows);
    }

    /**
     * Picks a uniformly random ID from all ranges of a label. The ranges are disjoint contiguous seed-ID
     * slices from {@link SeedPlan#labelRanges()}. Sampling across the aggregate span therefore matches
     * uniform sampling across the physical nodes with that label.
     */
    private long pickRandomId(List<NodeIdRange> ranges) {
        if (ranges == null || ranges.isEmpty()) {
            return 0L;
        }
        long total = 0L;
        for (var range : ranges) {
            total += range.size();
        }
        long pick = (long) (random.nextDouble() * total);
        for (var range : ranges) {
            var size = range.size();
            if (pick < size) {
                return range.startInclusive() + pick;
            }
            pick -= size;
        }
        var last = ranges.getLast();
        return last.endExclusive() - 1;
    }
}
