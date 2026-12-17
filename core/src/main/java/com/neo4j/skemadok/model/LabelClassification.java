package com.neo4j.skemadok.model;

import java.util.List;
import java.util.Objects;

/**
 * Manual classification of a label: role, optional parent and tag hosts.
 *
 * All three values can stay inconsistent while a user edits a document. The seedability check
 * rejects an inconsistent classification before any write. Load and migration never clear a parent
 * or host list.
 */
public record LabelClassification(LabelRole role, String parent, List<String> taggedEntities) {

    public LabelClassification {
        role = Objects.requireNonNull(role, "Label role must not be null");
        if (parent != null && parent.isBlank()) {
            throw new IllegalArgumentException("Label parent must not be blank");
        }
        taggedEntities = ModelValidation.copyOrderedNames(taggedEntities, "tag host");
    }
}
