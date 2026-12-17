package com.neo4j.skemadok.model;

import java.util.List;

/**
 * Observed node population of one label and the labels it co-occurs with.
 *
 * <p>Co-labels are a set of facts, so they are sorted on construction and duplicates are
 * rejected. The list is mutable in the JSON only. In memory it is an immutable snapshot.
 */
public record LabelStatistics(long nodeCount, List<String> coLabels) {

    public LabelStatistics {
        nodeCount = ModelValidation.requireCount(nodeCount, "Node count");
        coLabels = ModelValidation.copySortedNames(coLabels, "co-label");
    }
}
