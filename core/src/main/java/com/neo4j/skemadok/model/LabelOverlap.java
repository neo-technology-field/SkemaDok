package com.neo4j.skemadok.model;

/**
 * How many nodes carry both a label and one other label.
 *
 * <p>This is collection evidence, not persisted schema data: the saved model keeps only
 * node totals and co-label names. Keeping the full pair count in a named value lets
 * inference compare directions without treating a raw query row as domain data.
 */
public record LabelOverlap(String label, long sharedNodeCount) {

    public LabelOverlap {
        label = ModelValidation.requireName(label, "Label overlap");
        sharedNodeCount = ModelValidation.requireCount(sharedNodeCount, "Shared node count");
    }
}
