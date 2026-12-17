package com.neo4j.skemadok.model;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable, name-indexed collection of properties belonging to one label or relationship
 * type.
 *
 * <p>Properties are a nested collection rather than fields on their owner so property
 * annotation and statistics updates stay local to the property. Duplicate names are
 * rejected and iteration is name-sorted for deterministic JSON.
 */
public final class Properties implements Iterable<Property> {

    private final Map<String, Property> byName;
    private final List<Property> values;

    private Properties(Map<String, Property> byName) {
        this.byName = byName;
        this.values = ModelValidation.sortedValues(byName);
    }

    public static Properties of(Collection<Property> values) {
        return new Properties(ModelValidation.indexByName(values, Property::name, "property"));
    }

    public static Properties empty() {
        return new Properties(Map.of());
    }

    public Property get(String name) {
        return ModelValidation.getOrThrow(byName, name, "property");
    }

    public Optional<Property> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(byName.get(name));
    }

    public List<Property> values() {
        return values;
    }

    public int size() {
        return values.size();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    @Override
    public Iterator<Property> iterator() {
        return values.iterator();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof Properties properties && values.equals(properties.values));
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "Properties" + values;
    }
}
