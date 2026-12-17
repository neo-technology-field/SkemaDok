package com.neo4j.skemadok.model;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable, name-indexed relationship type collection.
 *
 * Names are unique identities. Iteration is name-sorted. A label and a relationship type can share
 * a name. This collection never contains labels, so lookups stay in the relationship namespace.
 */
public final class RelationshipTypes implements Iterable<RelationshipType> {

    private final Map<String, RelationshipType> byName;
    private final List<RelationshipType> values;

    private RelationshipTypes(Map<String, RelationshipType> byName) {
        this.byName = byName;
        this.values = ModelValidation.sortedValues(byName);
    }

    public static RelationshipTypes of(Collection<RelationshipType> values) {
        return new RelationshipTypes(
                ModelValidation.indexByName(values, RelationshipType::name, "relationship type"));
    }

    public static RelationshipTypes empty() {
        return new RelationshipTypes(Map.of());
    }

    public RelationshipType get(String name) {
        return ModelValidation.getOrThrow(byName, name, "relationship type");
    }

    public Optional<RelationshipType> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(byName.get(name));
    }

    public List<RelationshipType> values() {
        return values;
    }

    public int size() {
        return values.size();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    @Override
    public Iterator<RelationshipType> iterator() {
        return values.iterator();
    }

    @Override
    public boolean equals(Object other) {
        return this == other
                || (other instanceof RelationshipTypes types && values.equals(types.values));
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "RelationshipTypes" + values;
    }
}
