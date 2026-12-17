package com.neo4j.skemadok.schemafile;

import java.io.IOException;

/**
 * A schema file failed to parse or convert to the model.
 *
 * The message starts with a JSON pointer and a reason. The file facade adds the source path once.
 * The caller sees the file and location without the reader knowing the path and without losing the
 * cause.
 */
public class SchemaFormatException extends IOException {

    public SchemaFormatException(String message) {
        super(message);
    }

    public SchemaFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
