package com.neo4j.skemadok.model;

import java.util.List;
import java.util.Objects;

/**
 * The entity that a constraint or index targets.
 *
 * Names keep their declared order. The kind stays explicit. A composite constraint with several
 * labels keeps every label and never mixes with a relationship type of the same name.
 */
public record EntityTarget(EntityKind kind, List<String> names) {

    public EntityTarget {
        kind = Objects.requireNonNull(kind, "Entity kind must not be null");
        names = ModelValidation.copyOrderedNames(names, "target name");
    }
}
