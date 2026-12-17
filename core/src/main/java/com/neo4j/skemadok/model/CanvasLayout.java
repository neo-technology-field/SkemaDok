package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persisted canvas state for a view.
 *
 * {@code routeDirection} lets the frontend place labels along the flow and reroute edges after
 * reload. The record is immutable. Copy methods return a new instance. Construction and every
 * {@code with*} method copy both maps and every waypoint list.
 *
 * @param nodes each label name mapped to a canvas position; labels without an entry are
 *        auto-placed by the frontend
 * @param edgeWaypoints bend points by edge key {@code "RelType--StartLabel--EndLabel"}, empty
 *        until the user adds bends
 * @param zoom the viewport zoom factor
 * @param panX the viewport horizontal pan
 * @param panY the viewport vertical pan
 * @param hierarchyMode the user-chosen display mode: {@code "none"}, {@code "edges"} or
 *        {@code "boxes"}
 * @param routeDirection the layered-layout flow direction: {@code "LR"} or {@code "TB"}, or null
 *        when the bends came from another source
 */
public record CanvasLayout(
        Map<String, NodePosition> nodes,
        Map<String, List<NodePosition>> edgeWaypoints,
        double zoom,
        double panX,
        double panY,
        String hierarchyMode,
        String routeDirection) {

    public CanvasLayout {
        nodes = immutableNodes(nodes);
        edgeWaypoints = immutableWaypoints(edgeWaypoints);
    }

    public CanvasLayout() {
        this(new LinkedHashMap<>(), new LinkedHashMap<>(), 1.0, 0.0, 0.0, null, null);
    }

    public CanvasLayout withNodes(Map<String, NodePosition> nodes) {
        return new CanvasLayout(nodes, edgeWaypoints, zoom, panX, panY, hierarchyMode, routeDirection);
    }

    public CanvasLayout withEdgeWaypoints(Map<String, List<NodePosition>> edgeWaypoints) {
        return new CanvasLayout(nodes, edgeWaypoints, zoom, panX, panY, hierarchyMode, routeDirection);
    }

    public CanvasLayout withZoom(double zoom) {
        return new CanvasLayout(nodes, edgeWaypoints, zoom, panX, panY, hierarchyMode, routeDirection);
    }

    public CanvasLayout withPanX(double panX) {
        return new CanvasLayout(nodes, edgeWaypoints, zoom, panX, panY, hierarchyMode, routeDirection);
    }

    public CanvasLayout withPanY(double panY) {
        return new CanvasLayout(nodes, edgeWaypoints, zoom, panX, panY, hierarchyMode, routeDirection);
    }

    public CanvasLayout withHierarchyMode(String hierarchyMode) {
        return new CanvasLayout(nodes, edgeWaypoints, zoom, panX, panY, hierarchyMode, routeDirection);
    }

    public CanvasLayout withRouteDirection(String routeDirection) {
        return new CanvasLayout(nodes, edgeWaypoints, zoom, panX, panY, hierarchyMode, routeDirection);
    }

    public Map<String, NodePosition> getNodes() {
        return nodes;
    }

    public Map<String, List<NodePosition>> getEdgeWaypoints() {
        return edgeWaypoints;
    }

    public double getZoom() {
        return zoom;
    }

    public double getPanX() {
        return panX;
    }

    public double getPanY() {
        return panY;
    }

    public String getHierarchyMode() {
        return hierarchyMode;
    }

    public String getRouteDirection() {
        return routeDirection;
    }

    private static Map<String, NodePosition> immutableNodes(Map<String, NodePosition> values) {
        var copy = new LinkedHashMap<String, NodePosition>();
        if (values != null) {
            copy.putAll(values);
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, List<NodePosition>> immutableWaypoints(
            Map<String, List<NodePosition>> values) {
        var copy = new LinkedHashMap<String, List<NodePosition>>();
        if (values != null) {
            values.forEach((key, points) -> copy.put(key, points == null
                    ? null
                    : Collections.unmodifiableList(new ArrayList<>(points))));
        }
        return Collections.unmodifiableMap(copy);
    }
}
