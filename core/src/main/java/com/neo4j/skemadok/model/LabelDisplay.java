package com.neo4j.skemadok.model;

import java.util.List;

/**
 * User-owned presentation of a label.
 *
 * Colour stays a string or null. The UI owns the palette policy, so the model does not reject a
 * new colour form. Displayed property order is the user order and stays as selected.
 */
public record LabelDisplay(String colour, List<String> properties) {

    public LabelDisplay {
        properties = ModelValidation.copyOrderedNames(properties, "display property");
    }
}
