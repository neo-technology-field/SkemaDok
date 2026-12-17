package com.neo4j.skemadok.model;

/**
 * The graph entity kind that a constraint or index targets.
 *
 * The kind is part of the target because a node label and a relationship type can share a name.
 * Lookups never mix their constraints or indexes.
 */
public enum EntityKind {
    NODE,
    RELATIONSHIP
}
