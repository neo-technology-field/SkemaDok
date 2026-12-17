package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/**
 * The parameterised part of a relationship type: its variable slots and the concrete type names
 * collapsed into the family.
 *
 * <p>Positions identify slots, so they must be unique within a pattern. Construction sorts by
 * position so the stored and displayed order never depends on discovery order. Instances keep
 * their source order and reject duplicates: regenerating either from the current name would
 * discard what the database actually reported.
 */
public record RelationshipPattern(List<TypeParameter> parameters, List<String> instances) {

    public RelationshipPattern {
        parameters = sortedParameters(parameters);
        if (parameters.isEmpty()) {
            throw new IllegalArgumentException("A relationship pattern requires at least one parameter");
        }
        instances = ModelValidation.copyOrderedNames(instances, "relationship instance");
        if (instances.isEmpty()) {
            throw new IllegalArgumentException("A relationship pattern requires at least one instance");
        }
    }

    private static List<TypeParameter> sortedParameters(List<TypeParameter> parameters) {
        var copy = new ArrayList<>(ModelValidation.copyList(parameters, "Pattern parameter"));
        var positions = new HashSet<Integer>();
        for (var parameter : copy) {
            if (!positions.add(parameter.position())) {
                throw new IllegalArgumentException(
                        "Duplicate parameter position: " + parameter.position());
            }
        }
        copy.sort(Comparator.comparingInt(TypeParameter::position));
        return List.copyOf(copy);
    }
}
