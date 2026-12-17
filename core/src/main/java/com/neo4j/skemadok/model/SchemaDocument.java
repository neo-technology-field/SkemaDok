package com.neo4j.skemadok.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Root of the current schema model: one immutable snapshot of a database schema together with
 * the user's annotations, classification and canvas state.
 *
 * <p>The format version is deliberately absent. Version belongs to the file envelope, and every
 * in-memory document is current. The writer supplies the marker. Views and layouts are immutable
 * records, so a shallow immutable list copy is sufficient.
 */
public record SchemaDocument(
        Instant capturedAt,
        Instant lastEditedAt,
        DatabaseMetadata database,
        NodeLabels nodeLabels,
        RelationshipTypes relationshipTypes,
        Constraints constraints,
        List<SchemaIndex> indexes,
        List<ViewDefinition> views) {

    public SchemaDocument {
        database = Objects.requireNonNull(database, "Database metadata must not be null");
        nodeLabels = Objects.requireNonNull(nodeLabels, "Node labels must not be null");
        relationshipTypes = Objects.requireNonNull(relationshipTypes,
                "Relationship types must not be null");
        constraints = Objects.requireNonNull(constraints, "Constraints must not be null");
        indexes = ModelValidation.copyList(indexes, "Index");
        views = ModelValidation.copyList(views, "View");
    }

    public SchemaDocument withLastEditedAt(Instant lastEditedAt) {
        return new SchemaDocument(capturedAt, lastEditedAt, database, nodeLabels,
                relationshipTypes, constraints, indexes, views);
    }

    public SchemaDocument withViews(List<ViewDefinition> views) {
        return new SchemaDocument(capturedAt, lastEditedAt, database, nodeLabels,
                relationshipTypes, constraints, indexes, views);
    }
}
