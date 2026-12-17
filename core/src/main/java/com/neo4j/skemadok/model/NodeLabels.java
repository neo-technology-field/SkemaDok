package com.neo4j.skemadok.model;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable, name-indexed collection of node labels.
 *
 * <p>The backing map never escapes: callers get lookup, iteration and a sorted value list.
 * Duplicate identities are rejected because a document with two {@code Person} labels has
 * no single answer to "which properties does Person have". Value equality comes from the
 * sorted values so two documents built in different order compare equal.
 */
public final class NodeLabels implements Iterable<NodeLabel> {

    private final Map<String, NodeLabel> byName;
    private final List<NodeLabel> values;

    private NodeLabels(Map<String, NodeLabel> byName) {
        this.byName = byName;
        this.values = ModelValidation.sortedValues(byName);
    }

    public static NodeLabels of(Collection<NodeLabel> values) {
        return new NodeLabels(ModelValidation.indexByName(values, NodeLabel::name, "label"));
    }

    public static NodeLabels empty() {
        return new NodeLabels(Map.of());
    }

    public NodeLabel get(String name) {
        return ModelValidation.getOrThrow(byName, name, "label");
    }

    public Optional<NodeLabel> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(byName.get(name));
    }

    public List<NodeLabel> values() {
        return values;
    }

    public int size() {
        return values.size();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    @Override
    public Iterator<NodeLabel> iterator() {
        return values.iterator();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof NodeLabels labels && values.equals(labels.values));
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "NodeLabels" + values;
    }
}
