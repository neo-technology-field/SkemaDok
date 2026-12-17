package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.model.SchemaDocument;

/**
 * Current-format reader: verifies the 2.0 envelope and delegates every key, type and binding
 * rule to {@link SchemaJson}.
 */
public final class SchemaV2Reader implements SchemaReader {

    private final SchemaJson json;

    public SchemaV2Reader(SchemaJson json) {
        if (json == null) {
            throw new IllegalArgumentException("SchemaJson must not be null");
        }
        this.json = json;
    }

    @Override
    public String version() {
        return SchemaJson.CURRENT_VERSION;
    }

    @Override
    public SchemaDocument read(ObjectNode root) throws SchemaFormatException {
        return json.decodeCurrent(root);
    }
}
