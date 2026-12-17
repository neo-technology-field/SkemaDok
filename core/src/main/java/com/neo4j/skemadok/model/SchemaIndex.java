package com.neo4j.skemadok.model;

import java.util.List;
import java.util.Objects;

/**
 * Metadata for one database index.
 *
 * <p>Index entries are replaced wholesale on every collection and are never annotated by
 * the user. The index configuration is preserved as the exact string the server reported,
 * including JSON encoded as text. Parsing or rewriting it here would risk losing options
 * this build does not model.
 */
public record SchemaIndex(
        String name,
        String type,
        EntityTarget target,
        List<String> properties,
        String state,
        long readCount,
        String indexConfig) {

    public SchemaIndex {
        name = ModelValidation.requireName(name, "Index name");
        type = ModelValidation.requireText(type, "Index type");
        target = Objects.requireNonNull(target, "Index target must not be null");
        properties = ModelValidation.copyOrderedNames(properties, "index property");
        state = ModelValidation.requireText(state, "Index state");
        readCount = ModelValidation.requireCount(readCount, "Index read count");
        indexConfig = ModelValidation.requireText(indexConfig, "Index config");
    }
}
