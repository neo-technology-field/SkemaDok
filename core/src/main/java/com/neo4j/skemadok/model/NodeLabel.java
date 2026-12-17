package com.neo4j.skemadok.model;

import java.util.Objects;

/**
 * One node label with collected facts and user settings kept apart.
 *
 * Collection replaces statistics. Classification, annotations and display survive until the user
 * changes them. The record is immutable. Copy methods return a new instance, so merge never
 * mutates an input document.
 */
public record NodeLabel(
        String name,
        LabelStatistics statistics,
        Properties properties,
        LabelClassification classification,
        Annotations annotations,
        LabelDisplay display,
        boolean removed) {

    public NodeLabel {
        name = ModelValidation.requireName(name, "Label name");
        statistics = Objects.requireNonNull(statistics, "Label statistics must not be null");
        properties = Objects.requireNonNull(properties, "Label properties must not be null");
        classification = Objects.requireNonNull(classification, "Label classification must not be null");
        annotations = Objects.requireNonNull(annotations, "Label annotations must not be null");
        display = Objects.requireNonNull(display, "Label display must not be null");
    }

    public NodeLabel withClassification(LabelClassification classification) {
        return new NodeLabel(name, statistics, properties, classification, annotations, display, removed);
    }

    public NodeLabel withAnnotations(Annotations annotations) {
        return new NodeLabel(name, statistics, properties, classification, annotations, display, removed);
    }

    public NodeLabel withDisplay(LabelDisplay display) {
        return new NodeLabel(name, statistics, properties, classification, annotations, display, removed);
    }

    public NodeLabel withProperties(Properties properties) {
        return new NodeLabel(name, statistics, properties, classification, annotations, display, removed);
    }

    public NodeLabel withRemoved(boolean removed) {
        return new NodeLabel(name, statistics, properties, classification, annotations, display, removed);
    }
}
