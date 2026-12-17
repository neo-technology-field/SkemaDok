package com.neo4j.skemadok.model;

import java.util.List;

/**
 * User-owned presentation of a relationship type.
 *
 * Displayed property order is the user order. Duplicates fail because the same property cannot
 * appear twice on one edge label.
 */
public record RelationshipDisplay(List<String> properties) {

    public RelationshipDisplay {
        properties = ModelValidation.copyOrderedNames(properties, "display property");
    }
}
