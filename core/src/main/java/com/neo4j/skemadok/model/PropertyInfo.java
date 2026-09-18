package com.neo4j.skemadok.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * A property as observed on a label or relationship type.
 * Types come from db.schema.nodeTypeProperties / db.schema.relTypeProperties.
 * Multiple types indicate schema drift (same property name, different value types across nodes).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record PropertyInfo(
        String name,
        List<String> types,
        boolean nullable,
        Long distinctValueCount,
        boolean distinctValueCountCapped,
        String description,
        String dataSource
) {
    public PropertyInfo {
        if (description == null) {
            description = "";
        }
        if (dataSource == null) {
            dataSource = "";
        }
    }

    /**
     * Structural constructor — annotation and distinct-value-count fields default to unset.
     */
    public PropertyInfo(String name, List<String> types, boolean nullable) {
        this(name, types, nullable, null, false, "", "");
    }

    /**
     * Structural + annotation constructor — distinct-value-count fields default to unset.
     */
    public PropertyInfo(String name, List<String> types, boolean nullable, String description, String dataSource) {
        this(name, types, nullable, null, false, description, dataSource);
    }

    public PropertyInfo withNullable(boolean nullable) {
        return new PropertyInfo(name, types, nullable, distinctValueCount, distinctValueCountCapped, description, dataSource);
    }

    public PropertyInfo withAnnotations(String description, String dataSource) {
        return new PropertyInfo(name, types, nullable, distinctValueCount, distinctValueCountCapped, description, dataSource);
    }

    /**
     * Attaches a distinct-value count collected via a capped dedupe query. {@code capped} is
     * true when the query hit its cap — the count is a lower bound, not an exact value.
     */
    public PropertyInfo withDistinctValueCount(long distinctValueCount, boolean capped) {
        return new PropertyInfo(name, types, nullable, distinctValueCount, capped, description, dataSource);
    }
}
