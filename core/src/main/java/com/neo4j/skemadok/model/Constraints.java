package com.neo4j.skemadok.model;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable, name-indexed constraint collection.
 *
 * This collection is the only constraint store. Entity lookups return the stored
 * {@link ConstraintDefinition} instances. A caller that reads a constraint and a caller that
 * filters for it see the same members and statistics. Node lookups and relationship lookups never
 * mix, even with the same name.
 */
public final class Constraints implements Iterable<ConstraintDefinition> {

    private final Map<String, ConstraintDefinition> byName;
    private final List<ConstraintDefinition> values;

    private Constraints(Map<String, ConstraintDefinition> byName) {
        this.byName = byName;
        this.values = ModelValidation.sortedValues(byName);
    }

    public static Constraints of(Collection<ConstraintDefinition> values) {
        return new Constraints(ModelValidation.indexByName(values, ConstraintDefinition::name, "constraint"));
    }

    public static Constraints empty() {
        return new Constraints(Map.of());
    }

    public ConstraintDefinition get(String name) {
        return ModelValidation.getOrThrow(byName, name, "constraint");
    }

    public Optional<ConstraintDefinition> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(byName.get(name));
    }

    /**
     * Constraints whose declared target is a node and whose target names include
     * {@code label}. Multi-label constraints appear under each of their labels.
     */
    public List<ConstraintDefinition> forNode(String label) {
        return values.stream()
                .filter(constraint -> constraint.target().kind() == EntityKind.NODE)
                .filter(constraint -> constraint.target().names().contains(label))
                .toList();
    }

    /**
     * Constraints whose declared target is a relationship and whose target names include
     * {@code type}.
     */
    public List<ConstraintDefinition> forRelationship(String type) {
        return values.stream()
                .filter(constraint -> constraint.target().kind() == EntityKind.RELATIONSHIP)
                .filter(constraint -> constraint.target().names().contains(type))
                .toList();
    }

    /**
     * Uniqueness constraints for a node label, in the same form as {@link #forNode(String)}.
     */
    public List<ConstraintDefinition> uniqueForNode(String label) {
        return forNode(label).stream().filter(ConstraintDefinition::uniqueness).toList();
    }

    /**
     * Uniqueness constraints for a relationship type.
     */
    public List<ConstraintDefinition> uniqueForRelationship(String type) {
        return forRelationship(type).stream().filter(ConstraintDefinition::uniqueness).toList();
    }

    public List<ConstraintDefinition> values() {
        return values;
    }

    public int size() {
        return values.size();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    @Override
    public Iterator<ConstraintDefinition> iterator() {
        return values.iterator();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof Constraints constraints && values.equals(constraints.values));
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "Constraints" + values;
    }
}
