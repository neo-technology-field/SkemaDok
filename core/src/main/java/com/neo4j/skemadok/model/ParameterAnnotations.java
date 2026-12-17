package com.neo4j.skemadok.model;

/**
 * Manual naming of one variable slot in a parameterised relationship type.
 *
 * <p>The name identifies the slot in generated documentation and in the UI, so it cannot be
 * blank. It is preserved exactly rather than trimmed, for the same reason label names are. The
 * version reader supplies the positional {@code v1}, {@code v2} default when a legacy file has
 * no name. The model does not invent one.
 */
public record ParameterAnnotations(String name, String description) {

    public ParameterAnnotations {
        name = ModelValidation.requireName(name, "Parameter name");
        description = ModelValidation.requireText(description, "Parameter description");
    }
}
