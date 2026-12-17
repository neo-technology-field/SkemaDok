package com.neo4j.skemadok.model;

/**
 * One label observed population. It is an ownership input and the label identity in a
 * {@link CollectedLabel}.
 *
 * A record keeps the node count available without a parallel map. The caller receives the same
 * value it supplied.
 */
public record LabelCount(String label, long nodeCount) {

    public LabelCount {
        label = ModelValidation.requireName(label, "Label count");
        nodeCount = ModelValidation.requireCount(nodeCount, "Node count");
    }
}
