package com.neo4j.skemadok.config;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.neo4j.skemadok.bulk.BulkParquetExporter;
import com.neo4j.skemadok.cli.CollectCommand;
import com.neo4j.skemadok.cli.MergeCommand;
import com.neo4j.skemadok.cli.SeedBulkCommand;
import com.neo4j.skemadok.cli.SeedCommand;
import com.neo4j.skemadok.generator.FreemarkerRenderer;
import com.neo4j.skemadok.merge.SchemaMerger;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.seeder.SchemaSeeder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the shared schema model into the application.
 *
 * Every consumer uses one JSON codec and one file facade. Commands receive the facade instead of
 * building a mapper. The CLI, the UI and the collector then read, migrate and replace a file by the
 * same rules.
 */
@Configuration
public class AppConfig {

    /**
     * Explicit ObjectMapper bean for the Jackson 2 HTTP converter.
     *
     * <p>Spring Boot 4 configures Jackson 3 for framework JSON by default. The schema
     * boundary is Jackson 2, so the application registers its own converter rather than
     * letting two incompatible trees meet at the controller.
     */
    @Bean
    public ObjectMapper objectMapper() {
        var factory = JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        return new ObjectMapper(factory)
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @Bean
    public SchemaJson schemaJson() {
        return new SchemaJson();
    }

    @Bean
    public SchemaFiles schemaFiles(SchemaJson schemaJson) {
        return SchemaFiles.standard(schemaJson);
    }

    // These classes live in skemadok-core and have no Spring annotations. They are registered here so the Spring DI factory in SkemaDokApplication can resolve them.

    @Bean
    public SchemaMerger schemaMerger() {
        return new SchemaMerger();
    }

    @Bean
    public CollectCommand collectCommand(SchemaFiles schemaFiles) {
        return new CollectCommand(schemaFiles);
    }

    @Bean
    public MergeCommand mergeCommand(SchemaMerger schemaMerger, SchemaFiles schemaFiles) {
        return new MergeCommand(schemaMerger, schemaFiles);
    }

    @Bean
    public SchemaSeeder schemaSeeder() {
        return new SchemaSeeder();
    }

    @Bean
    public SeedCommand seedCommand(SchemaSeeder schemaSeeder, SchemaFiles schemaFiles) {
        return new SeedCommand(schemaSeeder, schemaFiles);
    }

    @Bean
    public BulkParquetExporter bulkParquetExporter(FreemarkerRenderer freemarkerRenderer) {
        return new BulkParquetExporter(freemarkerRenderer);
    }

    @Bean
    public SeedBulkCommand seedBulkCommand(SchemaSeeder schemaSeeder, BulkParquetExporter bulkParquetExporter,
                                           SchemaFiles schemaFiles) {
        return new SeedBulkCommand(schemaSeeder, bulkParquetExporter, schemaFiles);
    }
}
