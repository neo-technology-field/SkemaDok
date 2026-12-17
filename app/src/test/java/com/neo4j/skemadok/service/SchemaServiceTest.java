package com.neo4j.skemadok.service;

import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.LabelClassification;
import com.neo4j.skemadok.model.LabelDisplay;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.LabelStatistics;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaFormatException;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaServiceTest {

    private final SchemaFiles files = SchemaFiles.standard(new SchemaJson());

    @Test
    void loadingALegacyFileReturnsCurrentWithoutWritingOrChangingEditTime(@TempDir Path dir)
            throws Exception {
        var file = dir.resolve("schema.json");
        Files.copy(CurrentModelFixtures.fixturePath("schemafile/legacy-v1-complete.json"), file);
        var before = Files.readAllBytes(file);
        var service = new SchemaService(files, Clock.fixed(
                Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC));
        service.setFilePath(file);

        var loaded = service.load();

        assertEquals("Person", loaded.nodeLabels().get("Person").name());
        assertEquals(Instant.parse("2026-11-03T11:00:00Z"), loaded.lastEditedAt());
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void springContextCreatesTheServiceThroughItsPublicConstructor() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(SchemaJson.class, SchemaJson::new);
            context.registerBean(SchemaFiles.class,
                    () -> SchemaFiles.standard(context.getBean(SchemaJson.class)));
            context.register(SchemaService.class);
            context.refresh();

            assertTrue(context.getBean(SchemaService.class) != null);
        }
    }

    @Test
    void savingWritesCurrentFormatAndUpdatesTheEditTimeOnce(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document());
        var editedAt = Instant.parse("2030-06-01T12:00:00Z");
        var service = new SchemaService(files, Clock.fixed(editedAt, ZoneOffset.UTC));
        service.setFilePath(file);

        service.save(document().withLastEditedAt(Instant.EPOCH));

        var saved = files.read(file);
        assertEquals(editedAt, saved.lastEditedAt());
        assertTrue(Files.readString(file).contains("skemadok/2.0"));
    }

    @Test
    void loadingBeforeTheFilePathIsSetThrowsIllegalState() {
        var service = new SchemaService(files);

        var failure = assertThrows(IllegalStateException.class, service::load);

        assertEquals(SchemaService.NOT_READY_MESSAGE, failure.getMessage());
    }

    @Test
    void anInvalidFileRaisesAFormatException(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        Files.writeString(file, "{\"$schema\":\"skemadok/2.0\"}");
        var service = new SchemaService(files);
        service.setFilePath(file);

        assertThrows(SchemaFormatException.class, service::load);
    }

    @Test
    void savingAViewWithAnInvalidNameRaisesAFormatExceptionAndLeavesTheFileIntact(@TempDir Path dir)
            throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document());
        var before = Files.readAllBytes(file);
        var service = new SchemaService(files);
        service.setFilePath(file);

        var invalid = new SchemaDocument(null, null,
                new DatabaseMetadata("", "neo4j", "5.26.0"),
                NodeLabels.empty(), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of(new com.neo4j.skemadok.model.ViewDefinition("")));

        assertThrows(SchemaFormatException.class, () -> service.save(invalid));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    private static SchemaDocument document() {
        var label = new NodeLabel("Person", new LabelStatistics(6, List.of()), Properties.empty(),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
        return new SchemaDocument(null, null, new DatabaseMetadata("", "neo4j", "5.26.0"),
                NodeLabels.of(List.of(label)), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of());
    }
}
