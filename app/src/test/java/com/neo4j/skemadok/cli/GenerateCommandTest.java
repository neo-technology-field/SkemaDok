package com.neo4j.skemadok.cli;

import com.neo4j.skemadok.generator.DocumentGenerator;
import com.neo4j.skemadok.generator.GenerateOptions;
import com.neo4j.skemadok.generator.PreviewResponse;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A generate read must open a legacy file through the boundary without rewriting it.
 */
class GenerateCommandTest {

    private final SchemaFiles files = SchemaFiles.standard(new SchemaJson());

    @Test
    void legacySourceIsReadOnceAndLeftUntouched(@TempDir Path dir) throws Exception {
        var source = dir.resolve("schema.json");
        Files.copy(CurrentModelFixtures.fixturePath("schemafile/legacy-v1-complete.json"), source);
        var before = Files.readAllBytes(source);
        var output = dir.resolve("schema-doc.txt");

        var command = new GenerateCommand(List.of(new TextGenerator()), files);
        int exitCode = new CommandLine(command)
                .execute("-s", source.toString(), "-f", "text", "-o", output.toString());

        assertEquals(0, exitCode);
        assertTrue(Files.exists(output));
        assertArrayEquals(before, Files.readAllBytes(source));
    }

    private static final class TextGenerator implements DocumentGenerator {

        @Override
        public String getFormat() {
            return "text";
        }

        @Override
        public String getFileExtension() {
            return "txt";
        }

        @Override
        public String getContentType() {
            return "text/plain";
        }

        @Override
        public PreviewResponse preview(SchemaDocument doc, GenerateOptions options) {
            return new PreviewResponse(List.of(), "", "", "");
        }

        @Override
        public Path generateForDownload(SchemaDocument doc, Map<String, byte[]> viewImages,
                                        Path outputDir, GenerateOptions options) throws IOException {
            var output = outputDir.resolve("schema-doc.txt");
            Files.writeString(output, doc.nodeLabels().get("Person").name());
            return output;
        }

        @Override
        public void generate(SchemaDocument doc, Path outputPath) throws IOException {
            Files.writeString(outputPath, doc.nodeLabels().get("Person").name());
        }
    }
}
