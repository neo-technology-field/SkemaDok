package com.neo4j.skemadok.model;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable collection of labels that co-occur with one label.
 *
 * Overlap labels are facts, not user order. Values are name-sorted and duplicates fail.
 * {@link #countWith(String)} returns zero for an absent label, so containment arithmetic needs no
 * special case.
 *
 * A label and a relationship type with the same name stay separate.
 */
public final class LabelOverlaps implements Iterable<LabelOverlap> {

    private final Map<String, LabelOverlap> byName;
    private final List<LabelOverlap> values;

    private LabelOverlaps(Map<String, LabelOverlap> byName) {
        this.byName = byName;
        this.values = ModelValidation.sortedValues(byName);
    }

    public static LabelOverlaps of(Collection<LabelOverlap> values) {
        return new LabelOverlaps(ModelValidation.indexByName(values, LabelOverlap::label, "label overlap"));
    }

    public static LabelOverlaps empty() {
        return new LabelOverlaps(Map.of());
    }

    public Optional<LabelOverlap> find(String label) {
        return label == null ? Optional.empty() : Optional.ofNullable(byName.get(label));
    }

    /**
     * The shared count for {@code label}, or zero when no overlap exists.
     */
    public long countWith(String label) {
        return find(label).map(LabelOverlap::sharedNodeCount).orElse(0L);
    }

    public List<LabelOverlap> values() {
        return values;
    }

    public int size() {
        return values.size();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    @Override
    public Iterator<LabelOverlap> iterator() {
        return values.iterator();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof LabelOverlaps overlaps && values.equals(overlaps.values));
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "LabelOverlaps" + values;
    }
}
