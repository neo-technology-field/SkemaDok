package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.model.SchemaDocument;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The only file boundary for schema documents.
 *
 * <p>A file carries a textual {@code $schema} marker, and an explicit registry maps the exact
 * token to one reader. There is no prefix matching, default version, release-number comparison
 * or reflection. Reading always returns the current model. Writing emits only the current
 * format. Replacement is atomic, and every failure leaves the existing target untouched.
 */
public final class SchemaFiles {

    private final SchemaJson json;
    private final Map<String, SchemaReader> readers;
    private final AtomicMove atomicMove;

    /**
     * Assembles an explicit registry. The current reader must be present. A registry without it
     * cannot write a document its own readers can consume.
     */
    public SchemaFiles(SchemaJson json, List<SchemaReader> readers) {
        this(json, readers, SchemaFiles::atomicMove);
    }

    /**
     * Test seam for an atomic replacement failure. Filesystems do not offer a portable way to
     * provoke one, and the failure path must still be demonstrated. Package-private: consumers
     * only see the public registry constructor.
     */
    SchemaFiles(SchemaJson json, List<SchemaReader> readers, AtomicMove atomicMove) {
        if (json == null) {
            throw new IllegalArgumentException("SchemaJson must not be null");
        }
        if (atomicMove == null) {
            throw new IllegalArgumentException("Atomic move must not be null");
        }
        if (readers == null) {
            throw new IllegalArgumentException("Readers must not be null");
        }
        var registry = new TreeMap<String, SchemaReader>();
        for (var reader : readers) {
            if (reader == null) {
                throw new IllegalArgumentException("A registered reader must not be null");
            }
            var version = reader.version();
            if (version == null || version.isBlank()) {
                throw new IllegalArgumentException("A registered reader must name its version");
            }
            if (registry.putIfAbsent(version, reader) != null) {
                throw new IllegalArgumentException("Duplicate schema reader version: " + version);
            }
        }
        if (!registry.containsKey(SchemaJson.CURRENT_VERSION)) {
            throw new IllegalArgumentException(
                    "Registry must include the current reader " + SchemaJson.CURRENT_VERSION);
        }
        this.json = json;
        this.readers = Map.copyOf(registry);
        this.atomicMove = atomicMove;
    }

    /**
     * The production assembly point: exactly the two supported versions.
     */
    public static SchemaFiles standard(SchemaJson json) {
        return new SchemaFiles(json, List.of(new SchemaV1Reader(), new SchemaV2Reader(json)));
    }

    /**
     * Parses the envelope, dispatches by exact version and returns the current document.
     */
    public SchemaDocument read(Path source) throws IOException {
        ObjectNode root;
        try (InputStream input = Files.newInputStream(source)) {
            root = json.parse(input);
        } catch (SchemaFormatException e) {
            throw at(source, e.getMessage(), e);
        } catch (JsonProcessingException e) {
            var reason = e.getOriginalMessage() == null
                    ? e.getClass().getSimpleName() : e.getOriginalMessage();
            throw at(source, "/: " + reason, e);
        }

        var marker = root.get("$schema");
        if (marker == null || marker.isNull() || !marker.isTextual()) {
            throw at(source, "/$schema: required string is missing or not a string. Supported: "
                    + supported() + ".");
        }
        var version = marker.textValue();
        var reader = readers.get(version);
        if (reader == null) {
            throw at(source, "/$schema: unsupported version '" + version + "'. Supported: "
                    + supported() + ".");
        }
        try {
            return reader.read(root);
        } catch (SchemaFormatException e) {
            throw at(source, e.getMessage(), e);
        } catch (RuntimeException e) {
            var reason = e.getMessage() == null || e.getMessage().isBlank()
                    ? e.getClass().getSimpleName() : e.getMessage();
            throw at(source, "/: " + reason, e);
        }
    }

    /**
     * Encodes the current document and replaces {@code target} atomically.
     */
    public void write(Path target, SchemaDocument document) throws IOException {
        var encoded = json.encode(document);
        var content = json.serialise(encoded) + "\n";
        var resolved = resolveTarget(target);
        var parent = resolved.toAbsolutePath().getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            throw new IOException("Target directory does not exist: " + parent);
        }

        var temporary = Files.createTempFile(parent, "." + resolved.getFileName() + ".", ".tmp");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8);
            if (Files.exists(resolved)) {
                preservePermissions(resolved, temporary);
            }
            atomicMove.move(temporary, resolved);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private String supported() {
        return String.join(", ", new TreeMap<>(readers).keySet());
    }

    private static SchemaFormatException at(Path source, String detail) {
        return new SchemaFormatException("Cannot read " + source + " at " + detail);
    }

    private static SchemaFormatException at(Path source, String detail, Throwable cause) {
        return new SchemaFormatException("Cannot read " + source + " at " + detail, cause);
    }

    /**
     * Follows an existing symlink so the save updates the intended file instead of replacing the
     * link. A dangling link or a non-regular target is an error before any temporary file exists.
     */
    private static Path resolveTarget(Path target) throws IOException {
        if (Files.isSymbolicLink(target)) {
            Path resolved;
            try {
                resolved = target.toRealPath();
            } catch (IOException e) {
                throw new IOException("Dangling schema-file symlink: " + target, e);
            }
            if (!Files.isRegularFile(resolved)) {
                throw new IOException("Schema-file symlink target is not a regular file: " + target);
            }
            return resolved;
        }
        if (Files.exists(target) && !Files.isRegularFile(target)) {
            throw new IOException("Schema-file target is not a regular file: " + target);
        }
        return target;
    }

    private static void preservePermissions(Path source, Path replacement) throws IOException {
        var view = Files.getFileAttributeView(source, PosixFileAttributeView.class);
        if (view == null) {
            return;
        }
        Files.setPosixFilePermissions(replacement, view.readAttributes().permissions());
    }

    private static void atomicMove(Path source, Path target) throws IOException {
        Files.move(source, target,
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Replacement operation, injectable only inside this package so the failure path can be
     * tested without a filesystem that refuses atomic moves.
     */
    @FunctionalInterface
    interface AtomicMove {

        void move(Path source, Path target) throws IOException;
    }
}
