package com.neo4j.skemadok.model;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable collection of label evidence.
 *
 * Construction validates that overlap targets exist and that both directions carry the same shared
 * count. A missing reverse entry fails even when the forward count is zero. The set does not
 * require a pair count below the independent totals, because separate reads can disagree. The set
 * has collection lifetime only and feeds role inference.
 */
public final class LabelEvidenceSet implements Iterable<LabelEvidence> {

    private final Map<String, LabelEvidence> byName;
    private final List<LabelEvidence> values;

    private LabelEvidenceSet(Map<String, LabelEvidence> byName) {
        this.byName = byName;
        this.values = ModelValidation.sortedValues(byName);
    }

    public static LabelEvidenceSet of(Collection<LabelEvidence> values) {
        var byName = ModelValidation.indexByName(values, LabelEvidence::label, "label evidence");
        for (var evidence : byName.values()) {
            for (var overlap : evidence.overlaps()) {
                var target = byName.get(overlap.label());
                if (target == null) {
                    throw new IllegalArgumentException("Unknown overlap target: " + overlap.label());
                }
                var reverse = target.overlaps().find(evidence.label());
                if (reverse.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Missing reverse overlap between " + evidence.label() + " and "
                                    + overlap.label());
                }
                if (reverse.get().sharedNodeCount() != overlap.sharedNodeCount()) {
                    throw new IllegalArgumentException(
                            "Asymmetric overlap between " + evidence.label() + " and "
                                    + overlap.label() + ": " + overlap.sharedNodeCount()
                                    + " vs " + reverse.get().sharedNodeCount());
                }
            }
        }
        return new LabelEvidenceSet(byName);
    }

    public static LabelEvidenceSet empty() {
        return new LabelEvidenceSet(Map.of());
    }

    public LabelEvidence get(String label) {
        return ModelValidation.getOrThrow(byName, label, "label evidence");
    }

    public Optional<LabelEvidence> find(String label) {
        return label == null ? Optional.empty() : Optional.ofNullable(byName.get(label));
    }

    public List<LabelEvidence> values() {
        return values;
    }

    public int size() {
        return values.size();
    }

    @Override
    public Iterator<LabelEvidence> iterator() {
        return values.iterator();
    }

    @Override
    public boolean equals(Object other) {
        return this == other
                || (other instanceof LabelEvidenceSet evidence && values.equals(evidence.values));
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "LabelEvidenceSet" + values;
    }
}
