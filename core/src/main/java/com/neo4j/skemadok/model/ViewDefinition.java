package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A user-defined subset of the schema for one domain area.
 *
 * A label or relationship type can belong to several views. Unpositioned nodes are auto-placed by
 * the frontend. The record is immutable. Copy methods return a new instance, so merge and readers
 * never share view state.
 *
 * @param name the view name
 * @param description the free-text view description, or an empty string
 * @param labels the node label names in the view
 * @param relationshipTypes the relationship type names in the view
 * @param layout per-node positions, viewport and waypoints, null until the user opens the view
 */
public record ViewDefinition(
        String name,
        String description,
        List<String> labels,
        List<String> relationshipTypes,
        CanvasLayout layout) {

    public ViewDefinition {
        description = description == null ? "" : description;
        labels = immutableList(labels);
        relationshipTypes = immutableList(relationshipTypes);
    }

    public ViewDefinition(String name) {
        this(name, "", List.of(), List.of(), null);
    }

    public ViewDefinition withName(String name) {
        return new ViewDefinition(name, description, labels, relationshipTypes, layout);
    }

    public ViewDefinition withDescription(String description) {
        return new ViewDefinition(name, description, labels, relationshipTypes, layout);
    }

    public ViewDefinition withLabels(List<String> labels) {
        return new ViewDefinition(name, description, labels, relationshipTypes, layout);
    }

    public ViewDefinition withRelationshipTypes(List<String> relationshipTypes) {
        return new ViewDefinition(name, description, labels, relationshipTypes, layout);
    }

    public ViewDefinition withLayout(CanvasLayout layout) {
        return new ViewDefinition(name, description, labels, relationshipTypes, layout);
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getLabels() {
        return labels;
    }

    public List<String> getRelationshipTypes() {
        return relationshipTypes;
    }

    public CanvasLayout getLayout() {
        return layout;
    }

    /**
     * Copies the list and keeps null elements so the codec can still report an invalid membership.
     */
    private static List<String> immutableList(List<String> values) {
        return values == null
                ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(values));
    }
}
