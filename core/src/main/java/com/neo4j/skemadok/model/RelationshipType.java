package com.neo4j.skemadok.model;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Metadata for one relationship type, plain or parameterised.
 *
 * Collection replaces statistics and pattern. Annotations, display and removed state survive. A
 * non-null pattern marks a family. A plain type has none. {@link #displayName()} derives the
 * human-readable slot form and never persists it.
 */
public record RelationshipType(
        String name,
        RelationshipStatistics statistics,
        Properties properties,
        RelationshipPattern pattern,
        Annotations annotations,
        RelationshipDisplay display,
        boolean removed) {

    public RelationshipType {
        name = ModelValidation.requireName(name, "Relationship type name");
        statistics = Objects.requireNonNull(statistics, "Relationship statistics must not be null");
        properties = Objects.requireNonNull(properties, "Relationship properties must not be null");
        annotations = Objects.requireNonNull(annotations, "Relationship annotations must not be null");
        display = Objects.requireNonNull(display, "Relationship display must not be null");
    }

    /**
     * Returns true when this entry is a family of names with a parameterised convention.
     */
    public boolean parameterised() {
        return pattern != null;
    }

    /**
     * Human-readable name: the plain type name, or the family base with one trailing
     * underscore removed and each slot named in position order, e.g. {@code KNOWS_{quarter}}.
     */
    public String displayName() {
        if (pattern == null) {
            return name;
        }
        var baseName = name.endsWith("_") ? name.substring(0, name.length() - 1) : name;
        return baseName + pattern.parameters().stream()
                .map(parameter -> "_{" + parameter.annotations().name() + "}")
                .collect(Collectors.joining());
    }

    public RelationshipType withAnnotations(Annotations annotations) {
        return new RelationshipType(name, statistics, properties, pattern, annotations, display, removed);
    }

    public RelationshipType withDisplay(RelationshipDisplay display) {
        return new RelationshipType(name, statistics, properties, pattern, annotations, display, removed);
    }

    public RelationshipType withProperties(Properties properties) {
        return new RelationshipType(name, statistics, properties, pattern, annotations, display, removed);
    }

    public RelationshipType withPattern(RelationshipPattern pattern) {
        return new RelationshipType(name, statistics, properties, pattern, annotations, display, removed);
    }

    public RelationshipType withRemoved(boolean removed) {
        return new RelationshipType(name, statistics, properties, pattern, annotations, display, removed);
    }
}
