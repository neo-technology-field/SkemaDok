package com.neo4j.skemadok.model;

import java.util.List;

/**
 * One property observation from the property procedure, before ownership is decided.
 *
 * <p>The observation keeps the full label combination because a combination row describes
 * the nodes plus the property, not a single label. Deciding which label owns the property
 * needs the whole combination and the population counts. A blank property name is allowed
 * because the procedure can emit a row without property evidence. Such an observation
 * contributes no {@link Property}.
 */
public record PropertyObservation(List<String> labels, String propertyName,
                                  List<String> types, boolean mandatory) {

    public PropertyObservation {
        labels = ModelValidation.copyOrderedNames(labels, "observation label");
        if (labels.isEmpty()) {
            throw new IllegalArgumentException("Property observation must name at least one label");
        }
        propertyName = ModelValidation.requireText(propertyName, "Property name");
        types = ModelValidation.copyStrings(types, "Observation type");
    }
}
