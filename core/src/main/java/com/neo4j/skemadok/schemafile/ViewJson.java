package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.model.CanvasLayout;
import com.neo4j.skemadok.model.NodePosition;
import com.neo4j.skemadok.model.ViewDefinition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * View and canvas JSON rules shared by the 2.0 codec and the 1.0 reader.
 *
 * The objects keep their field names, optional keys and defaults. The view and layout records are
 * immutable and copy their inputs, so the reader never shares the caller tree or another document
 * layout.
 */
final class ViewJson {

    private static final Set<String> VIEW_KEYS = Set.of(
            "name", "description", "labels", "relationshipTypes", "layout");
    private static final Set<String> LAYOUT_KEYS = Set.of(
            "nodes", "edgeWaypoints", "zoom", "panX", "panY", "hierarchyMode", "routeDirection");
    private static final Set<String> POSITION_KEYS = Set.of("x", "y");

    private ViewJson() {
    }

    static List<ViewDefinition> decodeViews(JsonNode node, String pointer)
            throws SchemaFormatException {
        var array = JsonAccess.requireArray(node, pointer);
        var views = new ArrayList<ViewDefinition>(array.size());
        for (int i = 0; i < array.size(); i++) {
            views.add(decodeView(array.get(i), JsonAccess.child(pointer, i)));
        }
        return List.copyOf(views);
    }

    static ViewDefinition decodeView(JsonNode node, String pointer) throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, VIEW_KEYS);
        var name = JsonAccess.requireName(object, "name", pointer);
        var description = JsonAccess.optionalText(object, "description", pointer, "");
        var labels = JsonAccess.optionalStringArray(object, "labels", pointer);
        var relationshipTypes = JsonAccess.optionalStringArray(
                object, "relationshipTypes", pointer);
        CanvasLayout layout = null;
        if (object.has("layout") && !object.get("layout").isNull()) {
            layout = decodeLayout(object.get("layout"), JsonAccess.child(pointer, "layout"));
        }
        return new ViewDefinition(name, description, labels, relationshipTypes, layout);
    }

    static CanvasLayout decodeLayout(JsonNode node, String pointer) throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, LAYOUT_KEYS);
        Map<String, NodePosition> nodes = new LinkedHashMap<>();
        Map<String, List<NodePosition>> edgeWaypoints = new LinkedHashMap<>();
        if (object.has("nodes") && !object.get("nodes").isNull()) {
            nodes = decodeNodes(object.get("nodes"), JsonAccess.child(pointer, "nodes"));
        }
        if (object.has("edgeWaypoints") && !object.get("edgeWaypoints").isNull()) {
            edgeWaypoints = decodeWaypoints(object.get("edgeWaypoints"),
                    JsonAccess.child(pointer, "edgeWaypoints"));
        }
        return new CanvasLayout(
                nodes,
                edgeWaypoints,
                positiveZoom(object, "zoom", pointer),
                JsonAccess.optionalNumber(object, "panX", pointer, 0.0),
                JsonAccess.optionalNumber(object, "panY", pointer, 0.0),
                JsonAccess.optionalText(object, "hierarchyMode", pointer, null),
                JsonAccess.optionalText(object, "routeDirection", pointer, null));
    }

    static void validateView(ViewDefinition view, String pointer) throws SchemaFormatException {
        if (view == null) {
            throw JsonAccess.error(pointer, "view must not be null");
        }
        if (view.getName() == null || view.getName().isBlank()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "name"), "must not be blank");
        }
        validateMembership(view.getLabels(), JsonAccess.child(pointer, "labels"));
        validateMembership(view.getRelationshipTypes(),
                JsonAccess.child(pointer, "relationshipTypes"));
        validateLayout(view.getLayout(), JsonAccess.child(pointer, "layout"));
    }

    /**
     * Membership lists are name strings. Null elements are rejected here so the writer can
     * never replace a readable document with a tree its own reader refuses. Absent lists keep
     * the existing empty-list default rather than inventing a new view shape.
     */
    private static void validateMembership(List<String> values, String pointer)
            throws SchemaFormatException {
        if (values == null) {
            return;
        }
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i) == null) {
                throw JsonAccess.error(JsonAccess.child(pointer, i),
                        "membership name must not be null");
            }
        }
    }

    private static void validateLayout(CanvasLayout layout, String pointer)
            throws SchemaFormatException {
        if (layout == null) {
            return;
        }
        if (!Double.isFinite(layout.getZoom()) || layout.getZoom() <= 0.0) {
            throw JsonAccess.error(JsonAccess.child(pointer, "zoom"),
                    "zoom must be finite and positive");
        }
        if (!Double.isFinite(layout.getPanX())) {
            throw JsonAccess.error(JsonAccess.child(pointer, "panX"), "must be finite");
        }
        if (!Double.isFinite(layout.getPanY())) {
            throw JsonAccess.error(JsonAccess.child(pointer, "panY"), "must be finite");
        }
        if (layout.getNodes() != null) {
            for (var entry : layout.getNodes().entrySet()) {
                validatePosition(entry.getValue(),
                        JsonAccess.child(JsonAccess.child(pointer, "nodes"), entry.getKey()));
            }
        }
        if (layout.getEdgeWaypoints() != null) {
            for (var entry : layout.getEdgeWaypoints().entrySet()) {
                var waypointPointer = JsonAccess.child(
                        JsonAccess.child(pointer, "edgeWaypoints"), entry.getKey());
                var points = entry.getValue();
                if (points == null) {
                    throw JsonAccess.error(waypointPointer, "waypoint list must not be null");
                }
                for (int i = 0; i < points.size(); i++) {
                    validatePosition(points.get(i), JsonAccess.child(waypointPointer, i));
                }
            }
        }
    }

    private static void validatePosition(NodePosition position, String pointer)
            throws SchemaFormatException {
        if (position == null) {
            throw JsonAccess.error(pointer, "position must not be null");
        }
        if (!Double.isFinite(position.x()) || !Double.isFinite(position.y())) {
            throw JsonAccess.error(pointer, "position coordinates must be finite");
        }
    }

    private static Map<String, NodePosition> decodeNodes(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        var nodes = new LinkedHashMap<String, NodePosition>();
        var names = object.fieldNames();
        while (names.hasNext()) {
            var name = names.next();
            nodes.put(name, decodePosition(object.get(name), JsonAccess.child(pointer, name)));
        }
        return nodes;
    }

    private static Map<String, List<NodePosition>> decodeWaypoints(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        var waypoints = new LinkedHashMap<String, List<NodePosition>>();
        var keys = object.fieldNames();
        while (keys.hasNext()) {
            var key = keys.next();
            var listPointer = JsonAccess.child(pointer, key);
            var array = JsonAccess.requireArray(object.get(key), listPointer);
            var points = new ArrayList<NodePosition>(array.size());
            for (int i = 0; i < array.size(); i++) {
                points.add(decodePosition(array.get(i), JsonAccess.child(listPointer, i)));
            }
            waypoints.put(key, points);
        }
        return waypoints;
    }

    private static NodePosition decodePosition(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, POSITION_KEYS);
        return new NodePosition(
                JsonAccess.requireNumber(object, "x", pointer),
                JsonAccess.requireNumber(object, "y", pointer));
    }

    private static double positiveZoom(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return 1.0;
        }
        var value = JsonAccess.optionalNumber(object, field, pointer, 1.0);
        if (value <= 0.0) {
            throw JsonAccess.error(JsonAccess.child(pointer, field),
                    "zoom must be finite and positive");
        }
        return value;
    }

    static ArrayNode encodeViewArray(List<ViewDefinition> views) {
        var array = JsonNodeFactory.instance.arrayNode();
        for (var view : views) {
            array.add(encodeView(view));
        }
        return array;
    }

    static ObjectNode encodeView(ViewDefinition view) {
        var object = JsonNodeFactory.instance.objectNode();
        object.put("name", view.getName());
        if (view.getDescription() != null) {
            object.put("description", view.getDescription());
        }
        if (view.getLabels() != null) {
            object.set("labels", stringArray(view.getLabels()));
        }
        if (view.getRelationshipTypes() != null) {
            object.set("relationshipTypes", stringArray(view.getRelationshipTypes()));
        }
        if (view.getLayout() != null) {
            object.set("layout", encodeLayout(view.getLayout()));
        }
        return object;
    }

    static ObjectNode encodeLayout(CanvasLayout layout) {
        var object = JsonNodeFactory.instance.objectNode();
        if (layout.getNodes() != null && !layout.getNodes().isEmpty()) {
            var nodes = JsonNodeFactory.instance.objectNode();
            layout.getNodes().forEach((name, position) -> nodes.set(name, encodePosition(position)));
            object.set("nodes", nodes);
        }
        if (layout.getEdgeWaypoints() != null && !layout.getEdgeWaypoints().isEmpty()) {
            var waypoints = JsonNodeFactory.instance.objectNode();
            layout.getEdgeWaypoints().forEach((key, points) -> {
                var array = JsonNodeFactory.instance.arrayNode();
                if (points != null) {
                    points.forEach(position -> array.add(encodePosition(position)));
                }
                waypoints.set(key, array);
            });
            object.set("edgeWaypoints", waypoints);
        }
        if (Double.compare(layout.getZoom(), 1.0) != 0) {
            object.put("zoom", layout.getZoom());
        }
        if (Double.compare(layout.getPanX(), 0.0) != 0) {
            object.put("panX", layout.getPanX());
        }
        if (Double.compare(layout.getPanY(), 0.0) != 0) {
            object.put("panY", layout.getPanY());
        }
        if (layout.getHierarchyMode() != null) {
            object.put("hierarchyMode", layout.getHierarchyMode());
        }
        if (layout.getRouteDirection() != null) {
            object.put("routeDirection", layout.getRouteDirection());
        }
        return object;
    }

    private static ObjectNode encodePosition(NodePosition position) {
        var object = JsonNodeFactory.instance.objectNode();
        object.put("x", position.x());
        object.put("y", position.y());
        return object;
    }

    private static ArrayNode stringArray(List<String> values) {
        var array = JsonNodeFactory.instance.arrayNode();
        values.forEach(array::add);
        return array;
    }
}
