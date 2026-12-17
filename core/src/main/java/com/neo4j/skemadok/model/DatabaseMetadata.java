package com.neo4j.skemadok.model;

/**
 * Identity of the database that a schema document describes.
 *
 * The values are descriptive text, not configuration. A missing 1.0 field becomes an empty string
 * at the file boundary. A guessed address or server version cannot look like a captured value.
 */
public record DatabaseMetadata(String address, String name, String version) {

    public DatabaseMetadata {
        address = ModelValidation.requireText(address, "Database address");
        name = ModelValidation.requireText(name, "Database name");
        version = ModelValidation.requireText(version, "Database version");
    }
}
