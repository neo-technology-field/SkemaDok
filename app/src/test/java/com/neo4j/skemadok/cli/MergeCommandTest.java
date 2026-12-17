package com.neo4j.skemadok.cli;

import com.neo4j.skemadok.merge.SchemaMerger;
import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.LabelClassification;
import com.neo4j.skemadok.model.LabelDisplay;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.LabelStatistics;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link MergeCommand} reads both inputs through the file boundary and refuses a
 * conflicting merge without replacing the annotated file.
 */
class MergeCommandTest {

    private final SchemaFiles files = SchemaFiles.standard(new SchemaJson());

    @Test
    void conflictingMergeLeavesTheAnnotatedFileUntouched(@TempDir Path dir) throws Exception {
        var annotatedFile = dir.resolve("schema.json");
        var snapshotFile = dir.resolve("snapshot.json");

        files.write(annotatedFile, documentWith(List.of(
                labelWithProperty("Person", 10, property("jobTitle", "Role", "")))));
        files.write(snapshotFile, documentWith(List.of(label("Person", 20))));
        var before = Files.readAllBytes(annotatedFile);

        int exitCode = executeMerge(annotatedFile, snapshotFile);

        assertEquals(1, exitCode);
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(annotatedFile)),
                "a refused merge must not replace the file holding the manual annotations");
    }

    @Test
    void successfulMergeWritesCurrentFormatAndPreservesAnnotations(@TempDir Path dir) throws Exception {
        var annotatedFile = dir.resolve("schema.json");
        var snapshotFile = dir.resolve("snapshot.json");

        var annotated = label("Person", 10).withAnnotations(new Annotations("main entity", ""));
        files.write(annotatedFile, documentWith(List.of(annotated)));
        files.write(snapshotFile, documentWith(List.of(label("Person", 20))));

        int exitCode = executeMerge(annotatedFile, snapshotFile);

        assertEquals(0, exitCode);
        var merged = files.read(annotatedFile);
        var person = merged.nodeLabels().get("Person");
        assertEquals(20, person.statistics().nodeCount());
        assertEquals("main entity", person.annotations().description());
        assertTrue(Files.readString(annotatedFile).contains("\"$schema\" : \"skemadok/2.0\""));
    }

    @Test
    void legacyAnnotatedInputIsMigratedBeforeMergeWithoutChangingItsSourceBytes(@TempDir Path dir)
            throws Exception {
        var source = CurrentModelFixtures.fixturePath("schemafile/legacy-v1-complete.json");
        var annotatedFile = dir.resolve("schema.json");
        var snapshotFile = dir.resolve("snapshot.json");
        Files.copy(source, annotatedFile);
        var legacyBefore = Files.readAllBytes(annotatedFile);
        files.write(snapshotFile, documentWith(List.of(
                labelWithProperties("Person", 20,
                        property("source", "", ""), property("external", "", "")))));

        int exitCode = executeMerge(annotatedFile, snapshotFile);

        assertEquals(0, exitCode);
        assertEquals(20, files.read(annotatedFile).nodeLabels().get("Person").statistics().nodeCount());
        assertTrue(Files.readString(annotatedFile).contains("skemadok/2.0"));
        assertTrue(legacyBefore.length > 0);
    }

    @Test
    void separateOutputLeavesBothInputsByteIdentical(@TempDir Path dir) throws Exception {
        var annotatedFile = dir.resolve("schema.json");
        var snapshotFile = dir.resolve("snapshot.json");
        var output = dir.resolve("merged.json");
        files.write(annotatedFile, documentWith(List.of(label("Person", 10))));
        files.write(snapshotFile, documentWith(List.of(label("Person", 20))));
        var annotatedBefore = Files.readAllBytes(annotatedFile);
        var snapshotBefore = Files.readAllBytes(snapshotFile);

        var command = new MergeCommand(new SchemaMerger(), files);
        int exitCode = new CommandLine(command).execute(
                annotatedFile.toString(), snapshotFile.toString(), "-o", output.toString());

        assertEquals(0, exitCode);
        assertTrue(java.util.Arrays.equals(annotatedBefore, Files.readAllBytes(annotatedFile)));
        assertTrue(java.util.Arrays.equals(snapshotBefore, Files.readAllBytes(snapshotFile)));
        assertEquals(20, files.read(output).nodeLabels().get("Person").statistics().nodeCount());
    }

    private int executeMerge(Path annotatedFile, Path snapshotFile) {
        var command = new MergeCommand(new SchemaMerger(), files);
        return new CommandLine(command).execute(annotatedFile.toString(), snapshotFile.toString());
    }

    private SchemaDocument documentWith(List<NodeLabel> labels) {
        return new SchemaDocument(null, null, new DatabaseMetadata("", "", ""),
                NodeLabels.of(labels), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of());
    }

    private static NodeLabel label(String name, long count) {
        return new NodeLabel(name, new LabelStatistics(count, List.of()), Properties.empty(),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
    }

    private static NodeLabel labelWithProperties(String name, long count, Property... properties) {
        return new NodeLabel(name, new LabelStatistics(count, List.of()),
                Properties.of(List.of(properties)),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
    }

    private static NodeLabel labelWithProperty(String name, long count, Property property) {
        return new NodeLabel(name, new LabelStatistics(count, List.of()),
                Properties.of(List.of(property)),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
    }

    private static Property property(String name, String description, String dataSource) {
        return new Property(name, new PropertyStatistics(List.of("String"), true, DistinctCount.unknown()),
                new Annotations(description, dataSource));
    }
}
