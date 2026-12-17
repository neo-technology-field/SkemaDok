package com.neo4j.skemadok.model;

import java.util.Objects;

/**
 * One property of a node label or relationship type.
 *
 * <p>Collected statistics and manual annotations are separate components because they have
 * different update rules. Copy operations return new instances for the same reason: merge
 * constructs a document rather than mutating either input.
 */
public record Property(String name, PropertyStatistics statistics, Annotations annotations) {

    public Property {
        name = ModelValidation.requireName(name, "Property name");
        statistics = Objects.requireNonNull(statistics, "Property statistics must not be null");
        annotations = Objects.requireNonNull(annotations, "Property annotations must not be null");
    }

    public Property withAnnotations(Annotations annotations) {
        return new Property(name, statistics, annotations);
    }

    public Property withStatistics(PropertyStatistics statistics) {
        return new Property(name, statistics, annotations);
    }
}
