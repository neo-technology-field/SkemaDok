package com.neo4j.skemadok.model;

import java.util.List;
import java.util.Objects;

/**
 * One variable segment in a parameterised relationship type name.
 *
 * The position is the slot identity. Examples keep their observed order and never change when the
 * name changes. The annotations hold the user name and description.
 */
public record TypeParameter(
        int position,
        List<String> exampleValues,
        ParameterAnnotations annotations) {

    public TypeParameter {
        position = ModelValidation.requireCount(position, "Parameter position");
        exampleValues = ModelValidation.copyDistinctStrings(exampleValues, "parameter example");
        annotations = Objects.requireNonNull(annotations, "Parameter annotations must not be null");
    }
}
