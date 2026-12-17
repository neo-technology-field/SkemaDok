package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.ViewDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * File facade behaviour: exact-version dispatch, extensibility, source preservation and
 * failure-safe atomic writes. Acceptance cases V02, V04-V06 and S03.
 */
class SchemaFilesTest {

    private final SchemaJson codec = new SchemaJson();
    private final SchemaFiles files = SchemaFiles.standard(codec);

    @TempDir
    Path directory;

    @Test
    void v02ReadingTheLegacyFixtureTwiceLeavesTheSourceUnchanged() throws Exception {
        var source = directory.resolve("legacy.json");
        var bytes = fixture("legacy-v1-complete.json").getBytes(StandardCharsets.UTF_8);
        Files.write(source, bytes);

        var first = files.read(source);
        var second = files.read(source);

        assertNotSame(first, second);
        assertArrayEquals(bytes, Files.readAllBytes(source));
        assertEquals(Instant.parse("2026-11-03T11:00:00Z"), first.lastEditedAt());
        assertEquals(first.lastEditedAt(), second.lastEditedAt());
        assertEquals(first.nodeLabels().get("Person").annotations(),
                second.nodeLabels().get("Person").annotations());
    }

    @Test
    void v04MissingNullNumericAndUnknownVersionsFailAtTheMarker() throws Exception {
        var cases = List.of("{}", "{\"$schema\": null}", "{\"$schema\": 2}",
                "{\"$schema\": \"skemadok/9.0\"}");
        for (var content : cases) {
            var source = directory.resolve("case.json");
            var bytes = content.getBytes(StandardCharsets.UTF_8);
            Files.write(source, bytes);

            var failure = assertThrows(IOException.class, () -> files.read(source), content);

            assertTrue(failure.getMessage().contains(source.toString()), failure.getMessage());
            assertTrue(failure.getMessage().contains("/$schema"), failure.getMessage());
            assertTrue(failure.getMessage().contains("skemadok/1.0"), failure.getMessage());
            assertTrue(failure.getMessage().contains("skemadok/2.0"), failure.getMessage());
            assertArrayEquals(bytes, Files.readAllBytes(source));
        }
    }

    @Test
    void v04UnsupportedVersionNamesTheTokenAndSortedSupportedVersions() throws Exception {
        var source = write("unsupported.json", "{\"$schema\": \"skemadok/9.0\"}");

        var failure = assertThrows(SchemaFormatException.class, () -> files.read(source));

        assertTrue(failure.getMessage().contains(
                "/$schema: unsupported version 'skemadok/9.0'. Supported: skemadok/1.0, skemadok/2.0."),
                failure.getMessage());
    }

    @Test
    void i4V1DomainValidationFailuresCarryTheSourcePathAndLeaveBytesUnchanged()
            throws Exception {
        var cases = List.of(
                new DomainFailure("""
                        {"$schema": "skemadok/1.0",
                         "nodeLabels": [{"name": "Person", "nodeCount": 1,
                           "coLabels": ["A", "A"]}]}
                        """, "/nodeLabels/0/coLabels", "duplicate"),
                new DomainFailure("""
                        {"$schema": "skemadok/1.0",
                         "constraints": [
                           {"name": "c", "type": "UNIQUENESS", "entityType": "node",
                             "labelsOrTypes": ["Person"], "properties": ["source"]},
                           {"name": "c", "type": "UNIQUENESS", "entityType": "node",
                             "labelsOrTypes": ["Employee"], "properties": ["badge"]}]}
                        """, "/constraints", "duplicate"));
        for (int i = 0; i < cases.size(); i++) {
            var failureCase = cases.get(i);
            var source = write("domain-failure-" + i + ".json", failureCase.json());
            var bytes = Files.readAllBytes(source);

            var failure = assertThrows(SchemaFormatException.class,
                    () -> files.read(source));

            assertTrue(failure.getMessage().contains(source.toString()),
                    failure.getMessage());
            assertTrue(failure.getMessage().contains(failureCase.pointer()),
                    failure.getMessage());
            assertTrue(failure.getMessage().toLowerCase(java.util.Locale.ROOT)
                            .contains(failureCase.reason()),
                    failure.getMessage());
            assertArrayEquals(bytes, Files.readAllBytes(source));
        }
    }

    @Test
    void v05DuplicateObjectKeysAreRejectedBeforeDispatch() throws Exception {
        var source = write("duplicate.json", """
                {"$schema": "skemadok/1.0", "$schema": "skemadok/2.0"}
                """);
        var bytes = Files.readAllBytes(source);

        var failure = assertThrows(IOException.class, () -> files.read(source));

        assertTrue(failure.getMessage().contains(source.toString()), failure.getMessage());
        assertArrayEquals(bytes, Files.readAllBytes(source));
    }

    @Test
    void v08OrphanCompositeGroupFailsWithoutChangingTheSourceBytes() throws Exception {
        var source = write("orphan.json", """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 2, "compositeGroups":
                   [{"properties": ["source", "external"], "kind": "NODE_PROPERTY_UNIQUENESS",
                     "tupleDistinctCount": 2}]}],
                 "constraints": []}
                """);
        var bytes = Files.readAllBytes(source);

        var failure = assertThrows(SchemaFormatException.class, () -> files.read(source));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/compositeGroups/0"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("Person"), failure.getMessage());
        assertArrayEquals(bytes, Files.readAllBytes(source));
    }

    @Test
    void v05DuplicateNestedRoleKeysAreRejectedByTheStrictParser() throws Exception {
        var source = write("duplicate-role.json", """
                {"$schema": "skemadok/2.0", "capturedAt": null, "lastEditedAt": null,
                 "database": {"address": "", "name": "", "version": ""},
                 "nodeLabels": [{"name": "Person", "statistics": {"nodeCount": 1,
                   "coLabels": []}, "properties": [], "classification": {"role": "ENTITY",
                   "role": "TAG", "parent": null, "taggedEntities": []},
                   "annotations": {"description": "", "dataSource": ""},
                   "display": {"colour": null, "properties": []}, "removed": false}],
                 "relationshipTypes": [], "constraints": [], "indexes": [], "views": []}
                """);

        assertThrows(IOException.class, () -> files.read(source));
    }

    @Test
    void v06ARegisteredSyntheticReaderOwnsItsExactToken() throws Exception {
        var called = new AtomicBoolean();
        var expected = document("read-by-synthetic-reader");
        SchemaReader synthetic = new SchemaReader() {
            @Override
            public String version() {
                return "skemadok/synthetic";
            }

            @Override
            public SchemaDocument read(ObjectNode root) {
                called.set(true);
                return expected;
            }
        };
        var registry = new SchemaFiles(codec,
                List.of(synthetic, new SchemaV2Reader(codec)));
        var source = write("synthetic.json", "{\"$schema\": \"skemadok/synthetic\"}");

        var document = registry.read(source);

        assertSame(expected, document);
        assertTrue(called.get());
        var failure = assertThrows(IOException.class,
                () -> SchemaFiles.standard(codec).read(source));
        assertTrue(failure.getMessage().contains("unsupported version 'skemadok/synthetic'"),
                failure.getMessage());
    }

    @Test
    void registryRejectsDuplicatesNullReadersAndMissingCurrentReader() {
        assertThrows(IllegalArgumentException.class,
                () -> new SchemaFiles(codec, List.of(new SchemaV1Reader(),
                        new SchemaV2Reader(codec), new SchemaV2Reader(codec))));
        assertThrows(IllegalArgumentException.class,
                () -> new SchemaFiles(codec, java.util.Arrays.asList(
                        new SchemaV2Reader(codec), null)));
        assertThrows(IllegalArgumentException.class,
                () -> new SchemaFiles(codec, List.of(new SchemaV1Reader())));
    }

    @Test
    void s03EncodingFailureLeavesExistingBytesAndNoTemporaryFile() throws Exception {
        var target = write("schema.json", "original");
        var bytes = Files.readAllBytes(target);
        var view = new ViewDefinition(" ");
        var invalid = new SchemaDocument(Instant.EPOCH, null,
                new DatabaseMetadata("", "", ""), NodeLabels.empty(),
                RelationshipTypes.empty(), Constraints.empty(), List.of(), List.of(view));

        assertThrows(SchemaFormatException.class, () -> files.write(target, invalid));

        assertArrayEquals(bytes, Files.readAllBytes(target));
        assertEquals(List.of("schema.json"), names());
    }

    @Test
    void i2NullViewMembershipIsRejectedBeforeReplacingTheTarget() throws Exception {
        var target = write("schema.json", "original");
        var bytes = Files.readAllBytes(target);
        var view = new ViewDefinition("People")
                .withLabels(java.util.Arrays.asList("Person", null));
        var invalid = new SchemaDocument(Instant.EPOCH, null,
                new DatabaseMetadata("", "", ""), NodeLabels.empty(),
                RelationshipTypes.empty(), Constraints.empty(), List.of(), List.of(view));

        var failure = assertThrows(SchemaFormatException.class,
                () -> files.write(target, invalid));

        assertTrue(failure.getMessage().contains("/views/0/labels/1"),
                failure.getMessage());
        assertArrayEquals(bytes, Files.readAllBytes(target));
        assertEquals(List.of("schema.json"), names());
    }

    @Test
    void s03UnwritableDestinationLeavesExistingBytesAndNoTemporaryFile() throws Exception {
        var target = write("schema.json", "original");
        var bytes = Files.readAllBytes(target);
        var permissions = Files.getPosixFilePermissions(directory);
        try {
            Files.setPosixFilePermissions(directory,
                    PosixFilePermissions.fromString("r-x------"));

            assertThrows(IOException.class, () -> files.write(target, document("sample")));

            assertArrayEquals(bytes, Files.readAllBytes(target));
        } finally {
            Files.setPosixFilePermissions(directory, permissions);
        }
        assertEquals(List.of("schema.json"), names());
    }

    @Test
    void s03AtomicMoveFailureLeavesExistingBytesAndCleansOnlyItsOwnTemporaryFile()
            throws Exception {
        var target = write("schema.json", "original");
        var bytes = Files.readAllBytes(target);
        var failing = new SchemaFiles(codec,
                List.of(new SchemaV1Reader(), new SchemaV2Reader(codec)),
                (source, destination) -> {
                    throw new IOException("atomic move unavailable");
                });

        var failure = assertThrows(IOException.class,
                () -> failing.write(target, document("sample")));

        assertTrue(failure.getMessage().contains("atomic move unavailable"), failure.getMessage());
        assertArrayEquals(bytes, Files.readAllBytes(target));
        assertEquals(List.of("schema.json"), names());
    }

    @Test
    void s03AtomicMoveFailureOnASymlinkKeepsTheLinkTargetPermissionsAndSiblingsIntact()
            throws Exception {
        var real = write("real.json", "original");
        Files.setPosixFilePermissions(real, PosixFilePermissions.fromString("rw-r-----"));
        var link = directory.resolve("link.json");
        Files.createSymbolicLink(link, real.getFileName());
        var sibling = write("notes.txt", "keep me");
        var failing = new SchemaFiles(codec,
                List.of(new SchemaV1Reader(), new SchemaV2Reader(codec)),
                (source, destination) -> {
                    throw new AtomicMoveNotSupportedException(
                            source.toString(), destination.toString(), "cross-device link");
                });

        var failure = assertThrows(AtomicMoveNotSupportedException.class,
                () -> failing.write(link, document("sample")));

        assertEquals("cross-device link", failure.getReason());
        assertTrue(Files.isSymbolicLink(link));
        assertEquals(real.getFileName(), Files.readSymbolicLink(link));
        assertEquals("original", Files.readString(real));
        assertEquals("rw-r-----", PosixFilePermissions.toString(
                Files.getPosixFilePermissions(real)));
        assertEquals("keep me", Files.readString(sibling));
        assertEquals(List.of("link.json", "notes.txt", "real.json"), names());
    }

    @Test
    void writeResolvesAnExistingSymlinkAndPreservesItsPermissions() throws Exception {
        var real = write("real.json", "original");
        Files.setPosixFilePermissions(real, PosixFilePermissions.fromString("rw-r-----"));
        var link = directory.resolve("link.json");
        Files.createSymbolicLink(link, real.getFileName());

        files.write(link, document("updated"));

        assertTrue(Files.isSymbolicLink(link));
        assertEquals("rw-r-----", PosixFilePermissions.toString(
                Files.getPosixFilePermissions(real)));
        assertTrue(Files.readString(real).contains("updated"));
        assertEquals(List.of("link.json", "real.json"), names());
    }

    @Test
    void writeRejectsADanglingSymlinkWithoutCreatingTheTarget() throws Exception {
        var link = directory.resolve("dangling.json");
        Files.createSymbolicLink(link, Path.of("missing.json"));

        assertThrows(IOException.class, () -> files.write(link, document("sample")));

        assertTrue(Files.isSymbolicLink(link));
        assertFalse(Files.exists(directory.resolve("missing.json")));
        assertEquals(List.of("dangling.json"), names());
    }

    @Test
    void writePreservesPermissionsOfAnExistingRegularFile() throws Exception {
        var target = write("schema.json", "original");
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-r-----"));

        files.write(target, document("updated"));

        assertEquals("rw-r-----", PosixFilePermissions.toString(
                Files.getPosixFilePermissions(target)));
        var written = Files.readString(target);
        assertTrue(written.endsWith("\n"));
        assertTrue(written.startsWith("{\n"));
        assertEquals("updated", files.read(target).database().name());
    }

    @Test
    void writeDoesNotChangeTheDocumentEditTime() throws Exception {
        var target = directory.resolve("schema.json");
        var expected = Instant.parse("2024-02-03T04:05:06Z");

        files.write(target, document("sample").withLastEditedAt(expected));

        assertEquals(expected, files.read(target).lastEditedAt());
    }

    @Test
    void writeRefusesAMissingParentDirectory() {
        var target = directory.resolve("missing/schema.json");

        assertThrows(IOException.class, () -> files.write(target, document("sample")));
    }

    private Path write(String name, String content) throws IOException {
        var path = directory.resolve(name);
        Files.writeString(path, content);
        return path;
    }

    private List<String> names() throws IOException {
        try (var entries = Files.list(directory)) {
            return entries.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private static SchemaDocument document(String databaseName) {
        return new SchemaDocument(
                Instant.parse("2026-11-03T10:00:00Z"),
                null,
                new DatabaseMetadata("bolt://example.invalid:7687", databaseName, "5.26.0"),
                NodeLabels.empty(),
                RelationshipTypes.empty(),
                Constraints.empty(),
                List.of(),
                List.of());
    }

    private static String fixture(String name) throws Exception {
        try (var input = SchemaFilesTest.class.getResourceAsStream("/schemafile/" + name)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    private record DomainFailure(String json, String pointer, String reason) {
    }
}
