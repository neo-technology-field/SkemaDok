package com.neo4j.skemadok.service;

import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaFormatException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;

/**
 * File-backed schema access for the UI.
 *
 * <p>There is no in-memory document. Every read goes through the shared file boundary and
 * always returns the current model, whatever version the file carries. Every write encodes
 * the current format and replaces the target atomically.
 */
@Service
public class SchemaService {

    /**
     * Message for requests that arrive before the schema file path is registered.
     */
    public static final String NOT_READY_MESSAGE = "Schema not loaded. The UI is still starting up.";

    /**
     * Prefix for an IOException that reports a read failure of the stored schema file.
     */
    public static final String READ_FAILURE_PREFIX = "Failed to read schema document: ";

    /**
     * Prefix for an IOException that reports a write failure of the stored schema file.
     */
    public static final String PERSIST_FAILURE_PREFIX = "Failed to persist schema document: ";

    private final SchemaFiles files;
    private final Clock clock;
    private Path filePath;

    @Autowired
    public SchemaService(SchemaFiles files) {
        this(files, Clock.systemUTC());
    }

    /**
     * Test seam for the edit timestamp. Production callers use the system clock.
     */
    SchemaService(SchemaFiles files, Clock clock) {
        this.files = files;
        this.clock = clock;
    }

    /**
     * Registers the schema file path at UI startup.
     * Must be called before any request is handled.
     */
    public void setFilePath(Path path) {
        if (!Files.exists(path)) {
            throw new IllegalArgumentException("Schema file not found: " + path.toAbsolutePath());
        }
        this.filePath = path;
    }

    /**
     * Returns the filename of the schema file (e.g. {@code schema.json}).
     */
    public String getFileName() {
        assertReady();
        return filePath.getFileName().toString();
    }

    /**
     * Reads and migrates the schema document from disk without writing anything back.
     */
    public SchemaDocument load() throws IOException {
        assertReady();
        try {
            return files.read(filePath);
        } catch (SchemaFormatException e) {
            throw e;
        } catch (IOException e) {
            throw new IOException(READ_FAILURE_PREFIX + e.getMessage(), e);
        }
    }

    /**
     * Stamps the document with a fresh edit time and writes the current format atomically.
     */
    public void save(SchemaDocument document) throws IOException {
        assertReady();
        var edited = document.withLastEditedAt(Instant.now(clock));
        try {
            files.write(filePath, edited);
        } catch (SchemaFormatException e) {
            throw e;
        } catch (IOException e) {
            throw new IOException(PERSIST_FAILURE_PREFIX + e.getMessage(), e);
        }
    }

    private void assertReady() {
        if (filePath == null) {
            throw new IllegalStateException(NOT_READY_MESSAGE);
        }
    }
}
