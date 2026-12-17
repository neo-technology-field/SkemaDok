package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.Connection;
import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.ConstraintStatistics;
import com.neo4j.skemadok.model.ConstraintType;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.EntityKind;
import com.neo4j.skemadok.model.EntityTarget;
import com.neo4j.skemadok.model.LabelClassification;
import com.neo4j.skemadok.model.LabelDisplay;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.LabelStatistics;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.ParameterAnnotations;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.RelationshipDisplay;
import com.neo4j.skemadok.model.RelationshipPattern;
import com.neo4j.skemadok.model.RelationshipStatistics;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.SchemaIndex;
import com.neo4j.skemadok.model.TypeParameter;
import com.neo4j.skemadok.model.ViewDefinition;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Maps the 1.0 on-disk format to the model.
 *
 * The reader owns every 1.0 field name and default. It reads the JSON tree directly. A renamed or
 * removed field cannot hide as a permanent model field. Unknown fields fail with a JSON pointer.
 * Three derived relationship flags are recognised and ignored. The reader infers nothing: roles,
 * ownership, examples, tuple counts and co-label counts come from the file. Missing view keys use
 * the 1.0 defaults.
 */
public final class SchemaV1Reader implements SchemaReader {

    static final String VERSION = "skemadok/1.0";

    private static final Set<String> ROOT_KEYS = Set.of(
            "$schema", "capturedAt", "lastEditedAt", "databaseAddress", "databaseName",
            "databaseVersion", "nodeLabels", "relationshipTypes", "constraints", "indexes",
            "views");
    private static final Set<String> LABEL_KEYS = Set.of(
            "name", "nodeCount", "coLabels", "properties", "role", "extends",
            "taggedEntities", "description", "dataSource", "color", "displayProperties",
            "removed", "compositeGroups");
    private static final Set<String> PROPERTY_KEYS = Set.of(
            "name", "types", "nullable", "description", "dataSource", "distinctValueCount",
            "distinctValueCountCapped");
    private static final Set<String> RELATIONSHIP_KEYS = Set.of(
            "name", "count", "connections", "properties", "description", "dataSource",
            "typeParameters", "instances", "displayProperties", "removed", "parameterized",
            "isParameterized", "displayName");
    private static final Set<String> PARAMETER_KEYS = Set.of(
            "position", "name", "description", "exampleValues");
    private static final Set<String> CONNECTION_KEYS = Set.of(
            "startLabels", "endLabels", "count");
    private static final Set<String> CONSTRAINT_KEYS = Set.of(
            "name", "type", "entityType", "labelsOrTypes", "properties");
    private static final Set<String> COMPOSITE_GROUP_KEYS = Set.of(
            "properties", "kind", "tupleDistinctCount");
    private static final Set<String> INDEX_KEYS = Set.of(
            "name", "type", "entityType", "labelsOrTypes", "properties", "state",
            "readCount", "indexConfig");

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public SchemaDocument read(ObjectNode root) throws SchemaFormatException {
        var pointer = "";
        var version = JsonAccess.requireText(root, "$schema", pointer);
        if (!VERSION.equals(version)) {
            throw JsonAccess.error("/$schema",
                    "expected version '" + VERSION + "' but found '" + version + "'");
        }
        JsonAccess.rejectUnknown(root, pointer, ROOT_KEYS);

        var capturedAt = nullableInstant(root, "capturedAt", pointer);
        var lastEditedAt = nullableInstant(root, "lastEditedAt", pointer);
        var database = new DatabaseMetadata(
                JsonAccess.optionalText(root, "databaseAddress", pointer, ""),
                JsonAccess.optionalText(root, "databaseName", pointer, ""),
                JsonAccess.optionalText(root, "databaseVersion", pointer, ""));

        var constraints = new ArrayList<>(decodeConstraints(optionalArray(root, "constraints", pointer), "/constraints"));
        var nodeLabels = decodeLabels(optionalArray(root, "nodeLabels", pointer),
                "/nodeLabels", constraints);
        var relationshipTypes = decodeRelationships(optionalArray(root, "relationshipTypes", pointer), "/relationshipTypes");
        var indexes = decodeIndexes(optionalArray(root, "indexes", pointer),
                "/indexes");
        var views = ViewJson.decodeViews(optionalArray(root, "views", pointer),
                "/views");

        Constraints constraintSet;
        try {
            constraintSet = Constraints.of(constraints);
        } catch (IllegalArgumentException e) {
            throw wrap("/constraints", e);
        }
        return new SchemaDocument(capturedAt, lastEditedAt, database, nodeLabels,
                relationshipTypes, constraintSet, indexes, views);
    }

    // labels 

    private NodeLabels decodeLabels(ArrayNode array, String pointer,
            List<ConstraintDefinition> constraints) throws SchemaFormatException {
        var labels = new ArrayList<NodeLabel>(array.size());
        for (int i = 0; i < array.size(); i++) {
            labels.add(decodeLabel(array.get(i), JsonAccess.child(pointer, i), constraints));
        }
        try {
            return NodeLabels.of(labels);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException(pointer + ": " + e.getMessage(), e);
        }
    }

    private NodeLabel decodeLabel(JsonNode node, String pointer,
            List<ConstraintDefinition> constraints) throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, LABEL_KEYS);

        var name = JsonAccess.requireName(object, "name", pointer);
        var coLabels = JsonAccess.optionalStringArray(object, "coLabels", pointer);
        LabelStatistics statistics;
        try {
            statistics = new LabelStatistics(
                    JsonAccess.requireCount(object, "nodeCount", pointer), coLabels);
        } catch (IllegalArgumentException e) {
            throw wrap(JsonAccess.child(pointer, "coLabels"), e);
        }

        var properties = new ArrayList<Property>();
        for (var propertyNode : optionalArray(object, "properties", pointer)) {
            properties.add(decodeProperty(propertyNode,
                    JsonAccess.child(JsonAccess.child(pointer, "properties"),
                            properties.size())));
        }

        var role = decodeRole(object, pointer);
        var parent = JsonAccess.optionalText(object, "extends", pointer, null);
        if (parent != null && parent.isBlank()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "extends"),
                    "must not be blank");
        }
        var taggedEntities = JsonAccess.optionalStringArray(object, "taggedEntities", pointer);
        LabelClassification classification;
        try {
            classification = new LabelClassification(role, parent, taggedEntities);
        } catch (IllegalArgumentException e) {
            throw wrap(JsonAccess.child(pointer, "taggedEntities"), e);
        }
        var annotations = new Annotations(
                JsonAccess.optionalText(object, "description", pointer, ""),
                JsonAccess.optionalText(object, "dataSource", pointer, ""));
        var displayProperties = JsonAccess.optionalStringArray(object, "displayProperties",
                pointer);
        LabelDisplay display;
        try {
            display = new LabelDisplay(
                    JsonAccess.optionalText(object, "color", pointer, null), displayProperties);
        } catch (IllegalArgumentException e) {
            throw wrap(JsonAccess.child(pointer, "displayProperties"), e);
        }
        var removed = JsonAccess.optionalBoolean(object, "removed", pointer, false);

        var groups = optionalArray(object, "compositeGroups", pointer);
        for (int i = 0; i < groups.size(); i++) {
            attachCompositeGroup(constraints, name, groups.get(i),
                    JsonAccess.child(JsonAccess.child(pointer, "compositeGroups"), i));
        }

        try {
            return new NodeLabel(name, statistics, Properties.of(properties), classification,
                    annotations, display, removed);
        } catch (IllegalArgumentException e) {
            throw wrap(pointer, e);
        }
    }

    private static LabelRole decodeRole(ObjectNode label, String pointer)
            throws SchemaFormatException {
        if (!label.has("role")) {
            return LabelRole.ENTITY;
        }
        var node = label.get("role");
        if (node.isNull() || !node.isTextual()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "role"),
                    "role must be a non-null string");
        }
        try {
            return LabelRole.valueOf(node.textValue());
        } catch (IllegalArgumentException e) {
            throw JsonAccess.error(JsonAccess.child(pointer, "role"),
                    "unknown label role '" + node.textValue() + "'");
        }
    }

    private static Property decodeProperty(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, PROPERTY_KEYS);
        var name = JsonAccess.requireName(object, "name", pointer);
        try {
            return new Property(
                    name,
                    new PropertyStatistics(
                            JsonAccess.optionalStringArray(object, "types", pointer),
                            JsonAccess.optionalBoolean(object, "nullable", pointer, false),
                            decodeDistinctCount(object, pointer)),
                    new Annotations(
                            JsonAccess.optionalText(object, "description", pointer, ""),
                            JsonAccess.optionalText(object, "dataSource", pointer, "")));
        } catch (IllegalArgumentException e) {
            throw wrap(pointer, e);
        }
    }

    /**
     * Implements the legacy count/capped truth table. A capped value without a count is
     * contradictory and rejected rather than guessed. An uncapped count of zero is real
     * evidence and becomes {@code EXACT(0)}.
     */
    private static DistinctCount decodeDistinctCount(ObjectNode property, String pointer)
            throws SchemaFormatException {
        var cappedPointer = JsonAccess.child(pointer, "distinctValueCountCapped");
        var countPointer = JsonAccess.child(pointer, "distinctValueCount");

        Boolean capped = null;
        if (property.has("distinctValueCountCapped")
                && !property.get("distinctValueCountCapped").isNull()) {
            var node = property.get("distinctValueCountCapped");
            if (!node.isBoolean()) {
                throw JsonAccess.error(cappedPointer, "expected a boolean");
            }
            capped = node.booleanValue();
        }

        Long count = null;
        if (property.has("distinctValueCount") && !property.get("distinctValueCount").isNull()) {
            count = JsonAccess.asLong(property.get("distinctValueCount"), countPointer);
            if (count < 0) {
                throw JsonAccess.error(countPointer, "must be non-negative");
            }
        }

        if (count == null) {
            if (Boolean.TRUE.equals(capped)) {
                throw JsonAccess.error(countPointer, "capped count is absent");
            }
            return DistinctCount.unknown();
        }
        return Boolean.TRUE.equals(capped)
                ? DistinctCount.lowerBound(count)
                : DistinctCount.exact(count);
    }

    // composite statistics 

    /**
     * Attaches one legacy per-label group's observed tuple count to the authoritative root
     * constraints it describes. Set equality locates equivalent definitions only. Their stored
     * member order and identity are never replaced.
     */
    private static void attachCompositeGroup(List<ConstraintDefinition> constraints,
            String label, JsonNode node, String pointer) throws SchemaFormatException {
        var group = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(group, pointer, COMPOSITE_GROUP_KEYS);

        var members = JsonAccess.requireStringArray(group, "properties", pointer);
        if (members.size() < 2) {
            throw JsonAccess.error(JsonAccess.child(pointer, "properties"),
                    "a composite group requires at least two members");
        }
        if (new HashSet<>(members).size() != members.size()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "properties"),
                    "composite members must be distinct");
        }

        var kindText = JsonAccess.requireText(group, "kind", pointer);
        var kind = ConstraintType.parse(kindText)
                .filter(candidate -> candidate == ConstraintType.NODE_PROPERTY_UNIQUENESS
                        || candidate == ConstraintType.NODE_KEY)
                .orElseThrow(() -> JsonAccess.error(JsonAccess.child(pointer, "kind"),
                        "composite group kind must be a node uniqueness or node key constraint, was '"
                                + kindText + "'"));

        Long observed = JsonAccess.optionalLong(group, "tupleDistinctCount", pointer, null);
        if (observed != null && observed < 0) {
            throw JsonAccess.error(JsonAccess.child(pointer, "tupleDistinctCount"),
                    "must be non-negative");
        }

        var memberSet = Set.copyOf(members);
        var matches = new ArrayList<Integer>();
        for (int i = 0; i < constraints.size(); i++) {
            var constraint = constraints.get(i);
            if (constraint.target().kind() == EntityKind.NODE
                    && constraint.target().names().contains(label)
                    && constraint.kind().filter(kind::equals).isPresent()
                    && Set.copyOf(constraint.properties()).equals(memberSet)) {
                matches.add(i);
            }
        }
        if (matches.isEmpty()) {
            throw JsonAccess.error(pointer,
                    "no root constraint for label '" + label + "' with kind '" + kind
                            + "' and members " + members);
        }
        if (observed == null) {
            return;
        }
        for (var index : matches) {
            var constraint = constraints.get(index);
            var existing = constraint.statistics().tupleDistinctCount();
            if (existing != null && !existing.equals(observed)) {
                throw JsonAccess.error(pointer,
                        "contradictory tuple counts for label '" + label + "' and members "
                                + members + ": " + existing + " and " + observed);
            }
            constraints.set(index, new ConstraintDefinition(
                    constraint.name(),
                    constraint.type(),
                    constraint.target(),
                    constraint.properties(),
                    new ConstraintStatistics(observed)));
        }
    }

    // relationships 

    private RelationshipTypes decodeRelationships(ArrayNode array, String pointer)
            throws SchemaFormatException {
        var values = new ArrayList<RelationshipType>(array.size());
        for (int i = 0; i < array.size(); i++) {
            values.add(decodeRelationship(array.get(i), JsonAccess.child(pointer, i)));
        }
        try {
            return RelationshipTypes.of(values);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException(pointer + ": " + e.getMessage(), e);
        }
    }

    private RelationshipType decodeRelationship(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, RELATIONSHIP_KEYS);

        var name = JsonAccess.requireName(object, "name", pointer);
        var statistics = new RelationshipStatistics(
                JsonAccess.requireCount(object, "count", pointer),
                decodeConnections(optionalArray(object, "connections", pointer),
                        JsonAccess.child(pointer, "connections")));

        var properties = new ArrayList<Property>();
        for (var propertyNode : optionalArray(object, "properties", pointer)) {
            properties.add(decodeProperty(propertyNode,
                    JsonAccess.child(JsonAccess.child(pointer, "properties"),
                            properties.size())));
        }

        try {
            return new RelationshipType(
                    name,
                    statistics,
                    Properties.of(properties),
                    decodePattern(object, pointer),
                    new Annotations(
                            JsonAccess.optionalText(object, "description", pointer, ""),
                            JsonAccess.optionalText(object, "dataSource", pointer, "")),
                    new RelationshipDisplay(
                            JsonAccess.optionalStringArray(object, "displayProperties", pointer)),
                    JsonAccess.optionalBoolean(object, "removed", pointer, false));
        } catch (IllegalArgumentException e) {
            throw wrap(pointer, e);
        }
    }

    private static List<Connection> decodeConnections(ArrayNode array, String pointer)
            throws SchemaFormatException {
        var connections = new ArrayList<Connection>(array.size());
        for (int i = 0; i < array.size(); i++) {
            var position = JsonAccess.child(pointer, i);
            var object = JsonAccess.requireObject(array.get(i), position);
            JsonAccess.rejectUnknown(object, position, CONNECTION_KEYS);
            try {
                connections.add(new Connection(
                        JsonAccess.requireStringArray(object, "startLabels", position),
                        JsonAccess.requireStringArray(object, "endLabels", position),
                        JsonAccess.requireCount(object, "count", position)));
            } catch (IllegalArgumentException e) {
                throw wrap(position, e);
            }
        }
        return List.copyOf(connections);
    }

    private static RelationshipPattern decodePattern(ObjectNode relationship, String pointer)
            throws SchemaFormatException {
        var hasParameters = relationship.has("typeParameters")
                && !relationship.get("typeParameters").isNull();
        var hasInstances = relationship.has("instances")
                && !relationship.get("instances").isNull();

        if (!hasParameters) {
            if (hasInstances) {
                throw JsonAccess.error(JsonAccess.child(pointer, "instances"),
                        "instances without type parameters");
            }
            return null;
        }

        var parametersNode = JsonAccess.requireArray(relationship.get("typeParameters"),
                JsonAccess.child(pointer, "typeParameters"));
        if (parametersNode.isEmpty()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "typeParameters"),
                    "a parameterised type requires at least one parameter");
        }
        if (!hasInstances) {
            throw JsonAccess.error(JsonAccess.child(pointer, "instances"),
                    "a parameterised type requires instance names");
        }
        var instances = JsonAccess.requireStringArray(relationship, "instances", pointer);
        if (instances.isEmpty()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "instances"),
                    "a parameterised type requires at least one instance");
        }

        var parameters = new ArrayList<TypeParameter>(parametersNode.size());
        for (int i = 0; i < parametersNode.size(); i++) {
            var parameterPointer = JsonAccess.child(
                    JsonAccess.child(pointer, "typeParameters"), i);
            var parameter = JsonAccess.requireObject(parametersNode.get(i), parameterPointer);
            JsonAccess.rejectUnknown(parameter, parameterPointer, PARAMETER_KEYS);
            var position = JsonAccess.requireInt(parameter, "position", parameterPointer);
            if (position < 0) {
                throw JsonAccess.error(JsonAccess.child(parameterPointer, "position"),
                        "must be non-negative");
            }
            var name = JsonAccess.optionalText(parameter, "name", parameterPointer, null);
            if (name == null || name.isBlank()) {
                name = "v" + (position + 1);
            }
            try {
                parameters.add(new TypeParameter(
                        position,
                        JsonAccess.optionalStringArray(parameter, "exampleValues", parameterPointer),
                        new ParameterAnnotations(name,
                                JsonAccess.optionalText(parameter, "description",
                                        parameterPointer, ""))));
            } catch (IllegalArgumentException e) {
                throw wrap(parameterPointer, e);
            }
        }
        try {
            return new RelationshipPattern(parameters, instances);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException(JsonAccess.child(pointer, "typeParameters")
                    + ": " + e.getMessage(), e);
        }
    }

    // constraints and indexes 

    private static List<ConstraintDefinition> decodeConstraints(ArrayNode array, String pointer)
            throws SchemaFormatException {
        var values = new ArrayList<ConstraintDefinition>(array.size());
        for (int i = 0; i < array.size(); i++) {
            var position = JsonAccess.child(pointer, i);
            var object = JsonAccess.requireObject(array.get(i), position);
            JsonAccess.rejectUnknown(object, position, CONSTRAINT_KEYS);
            try {
                values.add(new ConstraintDefinition(
                        JsonAccess.requireName(object, "name", position),
                        JsonAccess.requireText(object, "type", position),
                        new EntityTarget(
                                entityKind(JsonAccess.requireText(object, "entityType", position),
                                        JsonAccess.child(position, "entityType")),
                                JsonAccess.optionalStringArray(object, "labelsOrTypes", position)),
                        JsonAccess.optionalStringArray(object, "properties", position),
                        new ConstraintStatistics(null)));
            } catch (IllegalArgumentException e) {
                throw wrap(position, e);
            }
        }
        return List.copyOf(values);
    }

    private static List<SchemaIndex> decodeIndexes(ArrayNode array, String pointer)
            throws SchemaFormatException {
        var values = new ArrayList<SchemaIndex>(array.size());
        for (int i = 0; i < array.size(); i++) {
            var position = JsonAccess.child(pointer, i);
            var object = JsonAccess.requireObject(array.get(i), position);
            JsonAccess.rejectUnknown(object, position, INDEX_KEYS);
            try {
                values.add(new SchemaIndex(
                        JsonAccess.requireName(object, "name", position),
                        JsonAccess.requireText(object, "type", position),
                        new EntityTarget(
                                entityKind(JsonAccess.requireText(object, "entityType", position),
                                        JsonAccess.child(position, "entityType")),
                                JsonAccess.optionalStringArray(object, "labelsOrTypes", position)),
                        JsonAccess.optionalStringArray(object, "properties", position),
                        JsonAccess.optionalText(object, "state", position, ""),
                        JsonAccess.optionalLong(object, "readCount", position, 0L),
                        JsonAccess.optionalText(object, "indexConfig", position, "")));
            } catch (IllegalArgumentException e) {
                throw wrap(position, e);
            }
        }
        return List.copyOf(values);
    }

    private static SchemaFormatException wrap(String pointer, IllegalArgumentException failure) {
        var reason = failure.getMessage() == null || failure.getMessage().isBlank()
                ? failure.getClass().getSimpleName() : failure.getMessage();
        return new SchemaFormatException(pointer + ": " + reason, failure);
    }

    private static EntityKind entityKind(String text, String pointer)
            throws SchemaFormatException {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "node" -> EntityKind.NODE;
            case "relationship" -> EntityKind.RELATIONSHIP;
            default -> throw JsonAccess.error(pointer,
                    "expected 'node' or 'relationship', was '" + text + "'");
        };
    }

    // shared helpers 

    private static ArrayNode optionalArray(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        }
        return JsonAccess.requireArray(object.get(field), JsonAccess.child(pointer, field));
    }

    private static Instant nullableInstant(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return null;
        }
        var fieldPointer = JsonAccess.child(pointer, field);
        var text = JsonAccess.asText(object.get(field), fieldPointer);
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw JsonAccess.error(fieldPointer, "expected an ISO-8601 timestamp");
        }
    }
}
