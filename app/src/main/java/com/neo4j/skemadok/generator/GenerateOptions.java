package com.neo4j.skemadok.generator;

/**
 * Controls which optional annotation fields are rendered in generated documentation.
 */
public record GenerateOptions(boolean includeDataSource) {

    /**
     * All optional sections enabled, used by the CLI path which has no interactive toggles.
     */
    public static GenerateOptions defaults() {
        return new GenerateOptions(true);
    }
}
