package com.neo4j.skemadok.model;

import java.util.List;
import java.util.Objects;

/**
 * Collected property facts: observed Cypher type names, nullability and distinct-count
 * evidence.
 *
 * <p>Types are stored as strings rather than the {@link PropertyType} enum so an
 * unrecognised future server type is preserved instead of dropped. Interpretation stays a
 * separate, existing concern. The distinct count keeps unknown and zero distinguishable:
 * zero is observed evidence, not the absence of a count.
 */
public record PropertyStatistics(List<String> types, boolean nullable, DistinctCount distinctCount) {

    public PropertyStatistics {
        types = ModelValidation.copyStrings(types, "Property types");
        distinctCount = Objects.requireNonNull(distinctCount, "Distinct count must not be null");
    }
}
