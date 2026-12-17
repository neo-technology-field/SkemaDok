package com.neo4j.skemadok.model;

import java.util.Objects;

/**
 * Temporary evidence for one label during role inference.
 *
 * The evidence shares the collected {@link LabelStatistics} object with the final {@link NodeLabel}.
 * There is no second node total. Overlap counts stay out of the saved document.
 *
 * {@link #standaloneNodes()} and {@link #containmentOf(String)} stay unclamped. Counts come from
 * separate reads and can observe concurrent writes. A negative standalone count or containment
 * above one shows that concurrency and is not a value to hide.
 */
public record LabelEvidence(
        String label,
        LabelStatistics statistics,
        Properties properties,
        long nodesWithOtherLabels,
        LabelOverlaps overlaps) {

    public LabelEvidence {
        label = ModelValidation.requireName(label, "Label evidence");
        statistics = Objects.requireNonNull(statistics, "Label statistics must not be null");
        properties = Objects.requireNonNull(properties, "Label properties must not be null");
        nodesWithOtherLabels = ModelValidation.requireCount(nodesWithOtherLabels,
                "Multi-label node count");
        overlaps = Objects.requireNonNull(overlaps, "Label overlaps must not be null");

        var overlapLabels = overlaps.values().stream().map(LabelOverlap::label).toList();
        if (!statistics.coLabels().equals(overlapLabels)) {
            throw new IllegalArgumentException(
                    "Overlap labels must match co-labels for label " + label);
        }
        if (overlaps.find(label).isPresent()) {
            throw new IllegalArgumentException("Self-overlap is not permitted: " + label);
        }
    }

    /**
     * Nodes with this label only. The value can be negative when the two reads saw different moments.
     * Keep that value as evidence of concurrent writes.
     */
    public long standaloneNodes() {
        return statistics.nodeCount() - nodesWithOtherLabels;
    }

    /**
     * Share of this label nodes that also carry {@code other}. A zero population gives 0.0.
     * Self-containment is 1.0 for a positive population. The value can exceed 1.0 when pair counts and
     * the independent total disagree.
     */
    public double containmentOf(String other) {
        if (statistics.nodeCount() == 0) {
            return 0.0;
        }
        if (label.equals(other)) {
            return 1.0;
        }
        return (double) overlaps.countWith(other) / statistics.nodeCount();
    }
}
