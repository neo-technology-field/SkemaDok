package com.neo4j.skemadok.model;

import java.util.List;

/**
 * One parameterised relationship family: the stable base name and all member type names.
 *
 * <p>The grouped type name adds a trailing {@code _} marker. The marker prevents a collision
 * with a plain relationship type that shares the same base.
 */
public record RelationshipFamily(String base, List<String> members) {

    public RelationshipFamily {
        members = List.copyOf(members);
    }

    public String groupedTypeName() {
        return base + "_";
    }
}
