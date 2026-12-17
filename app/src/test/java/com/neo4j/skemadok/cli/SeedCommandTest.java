package com.neo4j.skemadok.cli;

import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.seeder.SchemaSeeder;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A seed read must not write the source file, whatever version it carries.
 */
class SeedCommandTest {

    private final SchemaFiles files = SchemaFiles.standard(new SchemaJson());

    @Test
    void dryRunOnLegacyFileLeavesSourceBytesAndEditTimeUntouched(@TempDir Path dir) throws Exception {
        var source = dir.resolve("schema.json");
        Files.copy(CurrentModelFixtures.fixturePath("schemafile/legacy-v1-complete.json"), source);
        var before = Files.readAllBytes(source);
        var editedAt = files.read(source).lastEditedAt();

        var command = new SeedCommand(new SchemaSeeder(), files);
        int exitCode = new CommandLine(command)
                .execute(source.toString(), "-d", "neo4j", "--dry-run");

        assertEquals(0, exitCode);
        assertArrayEquals(before, Files.readAllBytes(source));
        assertEquals(editedAt, files.read(source).lastEditedAt());
    }
}
