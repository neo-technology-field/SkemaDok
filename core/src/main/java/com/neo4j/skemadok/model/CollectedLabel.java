package com.neo4j.skemadok.model;

import java.util.Objects;

/**
 * One label population with its attributed properties.
 *
 * The record keeps the original {@link LabelCount}, so later stages reuse the same label and count.
 * The property list can be empty. A label that owns nothing still appears in the document.
 */
public record CollectedLabel(LabelCount population, Properties properties) {

    public CollectedLabel {
        population = Objects.requireNonNull(population, "Label population must not be null");
        properties = Objects.requireNonNull(properties, "Collected properties must not be null");
    }
}
