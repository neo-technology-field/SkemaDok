package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.EntityKind;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.SchemaIndex;
import com.neo4j.skemadok.model.ViewDefinition;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The current whole-document JSON codec.
 *
 * <p>The mapper is private and fixed: strict duplicate-key detection, no scalar coercion,
 * unknown and missing creator properties rejected, and domain records carry no transport
 * annotations. Version 2 key, type and duplicate rules are validated before binding so a missing
 * count cannot become zero by Jackson's primitive default. Typed collections and the distinct
 * count have small boundary serializers because their wire shape is not their Java shape.
 */
public final class SchemaJson {

    public static final String CURRENT_VERSION = "skemadok/2.0";

    private static final Set<String> ROOT_KEYS = Set.of(
            "$schema", "capturedAt", "lastEditedAt", "database", "nodeLabels",
            "relationshipTypes", "constraints", "indexes", "views");
    private static final Set<String> DATABASE_KEYS = Set.of("address", "name", "version");
    private static final Set<String> LABEL_KEYS = Set.of(
            "name", "statistics", "properties", "classification", "annotations", "display",
            "removed");
    private static final Set<String> LABEL_STATISTICS_KEYS = Set.of("nodeCount", "coLabels");
    private static final Set<String> CLASSIFICATION_KEYS = Set.of(
            "role", "parent", "taggedEntities");
    private static final Set<String> ANNOTATION_KEYS = Set.of("description", "dataSource");
    private static final Set<String> LABEL_DISPLAY_KEYS = Set.of("colour", "properties");
    private static final Set<String> PROPERTY_KEYS = Set.of("name", "statistics", "annotations");
    private static final Set<String> PROPERTY_STATISTICS_KEYS = Set.of(
            "types", "nullable", "distinctCount");
    private static final Set<String> DISTINCT_COUNT_KEYS = Set.of("kind", "count");
    private static final Set<String> RELATIONSHIP_KEYS = Set.of(
            "name", "statistics", "properties", "pattern", "annotations", "display", "removed");
    private static final Set<String> RELATIONSHIP_STATISTICS_KEYS = Set.of(
            "count", "connections");
    private static final Set<String> CONNECTION_KEYS = Set.of(
            "startLabels", "endLabels", "count");
    private static final Set<String> RELATIONSHIP_DISPLAY_KEYS = Set.of("properties");
    private static final Set<String> PATTERN_KEYS = Set.of("parameters", "instances");
    private static final Set<String> PARAMETER_KEYS = Set.of(
            "position", "exampleValues", "annotations");
    private static final Set<String> PARAMETER_ANNOTATION_KEYS = Set.of("name", "description");
    private static final Set<String> CONSTRAINT_KEYS = Set.of(
            "name", "type", "target", "properties", "statistics");
    private static final Set<String> TARGET_KEYS = Set.of("kind", "names");
    private static final Set<String> CONSTRAINT_STATISTICS_KEYS = Set.of("tupleDistinctCount");
    private static final Set<String> INDEX_KEYS = Set.of(
            "name", "type", "target", "properties", "state", "readCount", "indexConfig");

    private final ObjectMapper mapper;

    public SchemaJson() {
        var factory = JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        var module = new SimpleModule("skemadok-boundary");
        module.addSerializer(NodeLabels.class, new NodeLabelsSerializer());
        module.addSerializer(RelationshipTypes.class, new RelationshipTypesSerializer());
        module.addSerializer(Constraints.class, new ConstraintsSerializer());
        module.addSerializer(Properties.class, new PropertiesSerializer());
        module.addSerializer(DistinctCount.class, new DistinctCountSerializer());
        module.addSerializer(ViewDefinition.class, new ViewDefinitionSerializer());
        module.addDeserializer(NodeLabels.class, new NodeLabelsDeserializer());
        module.addDeserializer(RelationshipTypes.class, new RelationshipTypesDeserializer());
        module.addDeserializer(Constraints.class, new ConstraintsDeserializer());
        module.addDeserializer(Properties.class, new PropertiesDeserializer());
        module.addDeserializer(DistinctCount.class, new DistinctCountDeserializer());
        this.mapper = new ObjectMapper(factory)
                .registerModule(new JavaTimeModule())
                .registerModule(module)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
    }

    /**
     * Parses one JSON document with strict duplicate-key detection and requires an object root.
     * The caller owns the stream. No domain conversion happens here.
     */
    public ObjectNode parse(InputStream input) throws IOException {
        var parser = mapper.createParser(input);
        var tree = mapper.readTree(parser);
        if (parser.nextToken() != null) {
            throw JsonAccess.error("", "unexpected content after the root object");
        }
        if (!(tree instanceof ObjectNode object)) {
            throw JsonAccess.error("", "root must be a JSON object");
        }
        return object;
    }

    /**
     * Requires the current envelope and converts a current tree to the model.
     */
    public SchemaDocument decodeCurrent(JsonNode root) throws SchemaFormatException {
        var object = JsonAccess.requireObject(root, "");
        var version = JsonAccess.requireText(object, "$schema", "");
        if (!CURRENT_VERSION.equals(version)) {
            throw JsonAccess.error("/$schema",
                    "expected version '" + CURRENT_VERSION + "' but found '" + version + "'");
        }
        validateCurrentObject(object, "");
        var body = (ObjectNode) object.deepCopy();
        body.remove("$schema");
        return decodeBody(body);
    }

    /**
     * Validates the supplied current document and emits a complete 2.0 tree. Encoding finishes
     * before a caller touches any destination file.
     */
    public ObjectNode encode(SchemaDocument document) throws SchemaFormatException {
        if (document == null) {
            throw JsonAccess.error("", "document must not be null");
        }
        validateForWrite(document);
        var root = mapper.createObjectNode();
        root.put("$schema", CURRENT_VERSION);
        try {
            var body = mapper.valueToTree(document);
            root.setAll((ObjectNode) body);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException("/: " + reasonOf(e), e);
        }
        return root;
    }

    /**
     * Pretty-prints an encoded tree without a trailing newline. Package-private because the
     * file facade owns byte-level output and the final newline.
     */
    String serialise(ObjectNode root) throws SchemaFormatException {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new SchemaFormatException("/: " + reasonOf(e), e);
        }
    }

    private SchemaDocument decodeBody(ObjectNode body) throws SchemaFormatException {
        var capturedAt = nullableInstant(body, "capturedAt", "");
        var lastEditedAt = nullableInstant(body, "lastEditedAt", "");
        var database = bind(JsonAccess.requireField(body, "database", ""),
                DatabaseMetadata.class, "/database");
        var nodeLabels = nodeLabels(body);
        var relationshipTypes = relationshipTypes(body);
        var constraints = constraints(body);
        var indexes = decodeArray(body, "indexes", SchemaIndex.class);
        var views = ViewJson.decodeViews(JsonAccess.requireField(body, "views", ""), "/views");
        return new SchemaDocument(capturedAt, lastEditedAt, database, nodeLabels,
                relationshipTypes, constraints, indexes, views);
    }

    private NodeLabels nodeLabels(ObjectNode body) throws SchemaFormatException {
        var values = decodeArray(body, "nodeLabels", NodeLabel.class);
        try {
            return NodeLabels.of(values);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException("/nodeLabels: " + e.getMessage(), e);
        }
    }

    private RelationshipTypes relationshipTypes(ObjectNode body) throws SchemaFormatException {
        var values = decodeArray(body, "relationshipTypes", RelationshipType.class);
        try {
            return RelationshipTypes.of(values);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException("/relationshipTypes: " + e.getMessage(), e);
        }
    }

    private Constraints constraints(ObjectNode body) throws SchemaFormatException {
        var values = decodeArray(body, "constraints", ConstraintDefinition.class);
        try {
            return Constraints.of(values);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException("/constraints: " + e.getMessage(), e);
        }
    }

    private <T> List<T> decodeArray(ObjectNode body, String field, Class<T> type)
            throws SchemaFormatException {
        var node = JsonAccess.requireField(body, field, "");
        var array = JsonAccess.requireArray(node, "/" + field);
        var values = new ArrayList<T>(array.size());
        for (int i = 0; i < array.size(); i++) {
            values.add(bind(array.get(i), type, "/" + field + "/" + i));
        }
        return List.copyOf(values);
    }

    private <T> T bind(JsonNode node, Class<T> type, String pointer) throws SchemaFormatException {
        try {
            return mapper.treeToValue(node, type);
        } catch (JsonProcessingException e) {
            throw new SchemaFormatException(pointer + ": " + reasonOf(e), e);
        } catch (IllegalArgumentException e) {
            throw new SchemaFormatException(pointer + ": " + reasonOf(e), e);
        }
    }

    private static Instant nullableInstant(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = JsonAccess.requireField(object, field, pointer);
        if (node.isNull()) {
            return null;
        }
        var text = JsonAccess.asText(node, JsonAccess.child(pointer, field));
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw JsonAccess.error(JsonAccess.child(pointer, field),
                    "expected an ISO-8601 timestamp");
        }
    }

    private static String reasonOf(Throwable failure) {
        var message = failure.getMessage();
        if (failure.getCause() != null && failure.getCause().getMessage() != null) {
            message = failure.getCause().getMessage();
        }
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    // current validation 

    private static void validateCurrentObject(ObjectNode object, String pointer)
            throws SchemaFormatException {
        JsonAccess.rejectUnknown(object, pointer, ROOT_KEYS);
        JsonAccess.requireField(object, "capturedAt", pointer);
        nullableTimestampShape(object, "capturedAt", pointer);
        JsonAccess.requireField(object, "lastEditedAt", pointer);
        nullableTimestampShape(object, "lastEditedAt", pointer);
        validateDatabase(JsonAccess.requireField(object, "database", pointer),
                JsonAccess.child(pointer, "database"));
        validateLabelArray(object, "nodeLabels", pointer);
        validateRelationshipArray(object, "relationshipTypes", pointer);
        validateConstraintArray(object, "constraints", pointer);
        validateIndexArray(object, "indexes", pointer);
        ViewJson.decodeViews(JsonAccess.requireField(object, "views", pointer),
                JsonAccess.child(pointer, "views"));
    }

    private static void nullableTimestampShape(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = JsonAccess.requireField(object, field, pointer);
        if (!node.isNull()) {
            JsonAccess.asText(node, JsonAccess.child(pointer, field));
        }
    }

    private static void validateDatabase(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, DATABASE_KEYS);
        JsonAccess.requireText(object, "address", pointer);
        JsonAccess.requireText(object, "name", pointer);
        JsonAccess.requireText(object, "version", pointer);
    }

    private static void validateLabelArray(ObjectNode parent, String field, String pointer)
            throws SchemaFormatException {
        var array = JsonAccess.requireArray(JsonAccess.requireField(parent, field, pointer),
                JsonAccess.child(pointer, field));
        for (int i = 0; i < array.size(); i++) {
            validateLabel(array.get(i), JsonAccess.child(JsonAccess.child(pointer, field), i));
        }
    }

    private static void validateLabel(JsonNode node, String pointer) throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, LABEL_KEYS);
        JsonAccess.requireName(object, "name", pointer);
        validateLabelStatistics(JsonAccess.requireField(object, "statistics", pointer),
                JsonAccess.child(pointer, "statistics"));
        validatePropertyArray(object, "properties", pointer);
        validateClassification(JsonAccess.requireField(object, "classification", pointer),
                JsonAccess.child(pointer, "classification"));
        validateAnnotations(JsonAccess.requireField(object, "annotations", pointer),
                JsonAccess.child(pointer, "annotations"));
        validateLabelDisplay(JsonAccess.requireField(object, "display", pointer),
                JsonAccess.child(pointer, "display"));
        JsonAccess.requireBoolean(object, "removed", pointer);
    }

    private static void validateLabelStatistics(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, LABEL_STATISTICS_KEYS);
        JsonAccess.requireCount(object, "nodeCount", pointer);
        JsonAccess.requireStringArray(object, "coLabels", pointer);
    }

    private static void validateClassification(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, CLASSIFICATION_KEYS);
        var role = JsonAccess.requireText(object, "role", pointer);
        try {
            LabelRole.valueOf(role);
        } catch (IllegalArgumentException e) {
            throw JsonAccess.error(JsonAccess.child(pointer, "role"),
                    "unknown label role '" + role + "'");
        }
        JsonAccess.nullableText(object, "parent", pointer);
        JsonAccess.requireStringArray(object, "taggedEntities", pointer);
    }

    private static void validateAnnotations(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, ANNOTATION_KEYS);
        JsonAccess.requireText(object, "description", pointer);
        JsonAccess.requireText(object, "dataSource", pointer);
    }

    private static void validateLabelDisplay(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, LABEL_DISPLAY_KEYS);
        JsonAccess.nullableText(object, "colour", pointer);
        JsonAccess.requireStringArray(object, "properties", pointer);
    }

    private static void validatePropertyArray(ObjectNode parent, String field, String pointer)
            throws SchemaFormatException {
        var array = JsonAccess.requireArray(JsonAccess.requireField(parent, field, pointer),
                JsonAccess.child(pointer, field));
        for (int i = 0; i < array.size(); i++) {
            validateProperty(array.get(i), JsonAccess.child(JsonAccess.child(pointer, field), i));
        }
    }

    private static void validateProperty(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, PROPERTY_KEYS);
        JsonAccess.requireName(object, "name", pointer);
        validatePropertyStatistics(JsonAccess.requireField(object, "statistics", pointer),
                JsonAccess.child(pointer, "statistics"));
        validateAnnotations(JsonAccess.requireField(object, "annotations", pointer),
                JsonAccess.child(pointer, "annotations"));
    }

    private static void validatePropertyStatistics(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, PROPERTY_STATISTICS_KEYS);
        JsonAccess.requireStringArray(object, "types", pointer);
        JsonAccess.requireBoolean(object, "nullable", pointer);
        validateDistinctCount(JsonAccess.requireField(object, "distinctCount", pointer),
                JsonAccess.child(pointer, "distinctCount"));
    }

    private static void validateDistinctCount(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, DISTINCT_COUNT_KEYS);
        var kind = JsonAccess.requireText(object, "kind", pointer);
        if (DistinctCount.Kind.UNKNOWN.name().equals(kind)) {
            if (object.has("count")) {
                throw JsonAccess.error(JsonAccess.child(pointer, "count"),
                        "count is forbidden for UNKNOWN");
            }
            return;
        }
        if (!DistinctCount.Kind.EXACT.name().equals(kind)
                && !DistinctCount.Kind.LOWER_BOUND.name().equals(kind)) {
            throw JsonAccess.error(JsonAccess.child(pointer, "kind"),
                    "unknown distinct-count kind '" + kind + "'");
        }
        JsonAccess.requireCount(object, "count", pointer);
    }

    private static void validateRelationshipArray(ObjectNode parent, String field, String pointer)
            throws SchemaFormatException {
        var array = JsonAccess.requireArray(JsonAccess.requireField(parent, field, pointer),
                JsonAccess.child(pointer, field));
        for (int i = 0; i < array.size(); i++) {
            validateRelationship(array.get(i),
                    JsonAccess.child(JsonAccess.child(pointer, field), i));
        }
    }

    private static void validateRelationship(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, RELATIONSHIP_KEYS);
        JsonAccess.requireName(object, "name", pointer);
        validateRelationshipStatistics(JsonAccess.requireField(object, "statistics", pointer),
                JsonAccess.child(pointer, "statistics"));
        validatePropertyArray(object, "properties", pointer);
        var pattern = JsonAccess.requireField(object, "pattern", pointer);
        if (!pattern.isNull()) {
            validatePattern(pattern, JsonAccess.child(pointer, "pattern"));
        }
        validateAnnotations(JsonAccess.requireField(object, "annotations", pointer),
                JsonAccess.child(pointer, "annotations"));
        validateRelationshipDisplay(JsonAccess.requireField(object, "display", pointer),
                JsonAccess.child(pointer, "display"));
        JsonAccess.requireBoolean(object, "removed", pointer);
    }

    private static void validateRelationshipStatistics(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, RELATIONSHIP_STATISTICS_KEYS);
        JsonAccess.requireCount(object, "count", pointer);
        var connections = JsonAccess.requireArray(
                JsonAccess.requireField(object, "connections", pointer),
                JsonAccess.child(pointer, "connections"));
        for (int i = 0; i < connections.size(); i++) {
            validateConnection(connections.get(i),
                    JsonAccess.child(JsonAccess.child(pointer, "connections"), i));
        }
    }

    private static void validateConnection(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, CONNECTION_KEYS);
        JsonAccess.requireStringArray(object, "startLabels", pointer);
        JsonAccess.requireStringArray(object, "endLabels", pointer);
        JsonAccess.requireCount(object, "count", pointer);
    }

    private static void validateRelationshipDisplay(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, RELATIONSHIP_DISPLAY_KEYS);
        JsonAccess.requireStringArray(object, "properties", pointer);
    }

    private static void validatePattern(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, PATTERN_KEYS);
        var parameters = JsonAccess.requireArray(
                JsonAccess.requireField(object, "parameters", pointer),
                JsonAccess.child(pointer, "parameters"));
        if (parameters.isEmpty()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "parameters"),
                    "a pattern requires at least one parameter");
        }
        for (int i = 0; i < parameters.size(); i++) {
            validateParameter(parameters.get(i),
                    JsonAccess.child(JsonAccess.child(pointer, "parameters"), i));
        }
        var instances = JsonAccess.requireStringArray(object, "instances", pointer);
        if (instances.isEmpty()) {
            throw JsonAccess.error(JsonAccess.child(pointer, "instances"),
                    "a pattern requires at least one instance");
        }
    }

    private static void validateParameter(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, PARAMETER_KEYS);
        if (JsonAccess.requireInt(object, "position", pointer) < 0) {
            throw JsonAccess.error(JsonAccess.child(pointer, "position"),
                    "must be non-negative");
        }
        JsonAccess.requireStringArray(object, "exampleValues", pointer);
        validateParameterAnnotations(JsonAccess.requireField(object, "annotations", pointer),
                JsonAccess.child(pointer, "annotations"));
    }

    private static void validateParameterAnnotations(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, PARAMETER_ANNOTATION_KEYS);
        JsonAccess.requireName(object, "name", pointer);
        JsonAccess.requireText(object, "description", pointer);
    }

    private static void validateConstraintArray(ObjectNode parent, String field, String pointer)
            throws SchemaFormatException {
        var array = JsonAccess.requireArray(JsonAccess.requireField(parent, field, pointer),
                JsonAccess.child(pointer, field));
        for (int i = 0; i < array.size(); i++) {
            validateConstraint(array.get(i),
                    JsonAccess.child(JsonAccess.child(pointer, field), i));
        }
    }

    private static void validateConstraint(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, CONSTRAINT_KEYS);
        JsonAccess.requireName(object, "name", pointer);
        JsonAccess.requireText(object, "type", pointer);
        validateTarget(JsonAccess.requireField(object, "target", pointer),
                JsonAccess.child(pointer, "target"));
        JsonAccess.requireStringArray(object, "properties", pointer);
        validateConstraintStatistics(JsonAccess.requireField(object, "statistics", pointer),
                JsonAccess.child(pointer, "statistics"));
    }

    private static void validateTarget(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, TARGET_KEYS);
        var kind = JsonAccess.requireText(object, "kind", pointer);
        try {
            EntityKind.valueOf(kind);
        } catch (IllegalArgumentException e) {
            throw JsonAccess.error(JsonAccess.child(pointer, "kind"),
                    "unknown entity kind '" + kind + "'");
        }
        JsonAccess.requireStringArray(object, "names", pointer);
    }

    private static void validateConstraintStatistics(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, CONSTRAINT_STATISTICS_KEYS);
        var count = JsonAccess.nullableLong(object, "tupleDistinctCount", pointer);
        if (count != null && count < 0) {
            throw JsonAccess.error(JsonAccess.child(pointer, "tupleDistinctCount"),
                    "must be non-negative");
        }
    }

    private static void validateIndexArray(ObjectNode parent, String field, String pointer)
            throws SchemaFormatException {
        var array = JsonAccess.requireArray(JsonAccess.requireField(parent, field, pointer),
                JsonAccess.child(pointer, field));
        for (int i = 0; i < array.size(); i++) {
            validateIndex(array.get(i), JsonAccess.child(JsonAccess.child(pointer, field), i));
        }
    }

    private static void validateIndex(JsonNode node, String pointer)
            throws SchemaFormatException {
        var object = JsonAccess.requireObject(node, pointer);
        JsonAccess.rejectUnknown(object, pointer, INDEX_KEYS);
        JsonAccess.requireName(object, "name", pointer);
        JsonAccess.requireText(object, "type", pointer);
        validateTarget(JsonAccess.requireField(object, "target", pointer),
                JsonAccess.child(pointer, "target"));
        JsonAccess.requireStringArray(object, "properties", pointer);
        JsonAccess.requireText(object, "state", pointer);
        JsonAccess.requireCount(object, "readCount", pointer);
        JsonAccess.requireText(object, "indexConfig", pointer);
    }

    private static void validateForWrite(SchemaDocument document) throws SchemaFormatException {
        var views = document.views();
        for (int i = 0; i < views.size(); i++) {
            ViewJson.validateView(views.get(i), "/views/" + i);
        }
    }

    // boundary serializers 

    private static final class NodeLabelsSerializer extends StdSerializer<NodeLabels> {

        private NodeLabelsSerializer() {
            super(NodeLabels.class);
        }

        @Override
        public void serialize(NodeLabels value, JsonGenerator generator,
                SerializerProvider provider) throws IOException {
            writeArray(generator, value.values());
        }
    }

    private static final class RelationshipTypesSerializer
            extends StdSerializer<RelationshipTypes> {

        private RelationshipTypesSerializer() {
            super(RelationshipTypes.class);
        }

        @Override
        public void serialize(RelationshipTypes value, JsonGenerator generator,
                SerializerProvider provider) throws IOException {
            writeArray(generator, value.values());
        }
    }

    private static final class ConstraintsSerializer extends StdSerializer<Constraints> {

        private ConstraintsSerializer() {
            super(Constraints.class);
        }

        @Override
        public void serialize(Constraints value, JsonGenerator generator,
                SerializerProvider provider) throws IOException {
            writeArray(generator, value.values());
        }
    }

    private static final class PropertiesSerializer extends StdSerializer<Properties> {

        private PropertiesSerializer() {
            super(Properties.class);
        }

        @Override
        public void serialize(Properties value, JsonGenerator generator,
                SerializerProvider provider) throws IOException {
            writeArray(generator, value.values());
        }
    }

    private static void writeArray(JsonGenerator generator, Iterable<?> values)
            throws IOException {
        generator.writeStartArray();
        for (var value : values) {
            generator.writeObject(value);
        }
        generator.writeEndArray();
    }

    private static final class DistinctCountSerializer extends StdSerializer<DistinctCount> {

        private DistinctCountSerializer() {
            super(DistinctCount.class);
        }

        @Override
        public void serialize(DistinctCount value, JsonGenerator generator,
                SerializerProvider provider) throws IOException {
            generator.writeStartObject();
            generator.writeStringField("kind", value.kind().name());
            if (value.kind() != DistinctCount.Kind.UNKNOWN) {
                generator.writeNumberField("count", value.count());
            }
            generator.writeEndObject();
        }
    }

    private static final class ViewDefinitionSerializer extends StdSerializer<ViewDefinition> {

        private ViewDefinitionSerializer() {
            super(ViewDefinition.class);
        }

        @Override
        public void serialize(ViewDefinition value, JsonGenerator generator,
                SerializerProvider provider) throws IOException {
            generator.writeTree(ViewJson.encodeView(value));
        }
    }

    private static final class NodeLabelsDeserializer extends StdDeserializer<NodeLabels> {

        private NodeLabelsDeserializer() {
            super(NodeLabels.class);
        }

        @Override
        public NodeLabels deserialize(JsonParser parser, DeserializationContext context)
                throws IOException {
            var type = context.getTypeFactory().constructCollectionType(List.class, NodeLabel.class);
            List<NodeLabel> values = context.readValue(parser, type);
            return NodeLabels.of(values);
        }
    }

    private static final class RelationshipTypesDeserializer
            extends StdDeserializer<RelationshipTypes> {

        private RelationshipTypesDeserializer() {
            super(RelationshipTypes.class);
        }

        @Override
        public RelationshipTypes deserialize(JsonParser parser, DeserializationContext context)
                throws IOException {
            var type = context.getTypeFactory()
                    .constructCollectionType(List.class, RelationshipType.class);
            List<RelationshipType> values = context.readValue(parser, type);
            return RelationshipTypes.of(values);
        }
    }

    private static final class ConstraintsDeserializer
            extends StdDeserializer<Constraints> {

        private ConstraintsDeserializer() {
            super(Constraints.class);
        }

        @Override
        public Constraints deserialize(JsonParser parser, DeserializationContext context)
                throws IOException {
            var type = context.getTypeFactory()
                    .constructCollectionType(List.class, ConstraintDefinition.class);
            List<ConstraintDefinition> values = context.readValue(parser, type);
            return Constraints.of(values);
        }
    }

    private static final class PropertiesDeserializer extends StdDeserializer<Properties> {

        private PropertiesDeserializer() {
            super(Properties.class);
        }

        @Override
        public Properties deserialize(JsonParser parser, DeserializationContext context)
                throws IOException {
            var type = context.getTypeFactory().constructCollectionType(List.class, Property.class);
            List<Property> values = context.readValue(parser, type);
            return Properties.of(values);
        }
    }

    private static final class DistinctCountDeserializer extends StdDeserializer<DistinctCount> {

        private DistinctCountDeserializer() {
            super(DistinctCount.class);
        }

        @Override
        public DistinctCount deserialize(JsonParser parser, DeserializationContext context)
                throws IOException {
            JsonNode node = parser.getCodec().readTree(parser);
            if (!node.isObject() || !node.has("kind") || !node.get("kind").isTextual()) {
                throw JsonMappingException.from(parser,
                        "distinct count requires a textual kind");
            }
            var kind = DistinctCount.Kind.valueOf(node.get("kind").textValue());
            if (kind == DistinctCount.Kind.UNKNOWN) {
                return DistinctCount.unknown();
            }
            if (!node.has("count") || !node.get("count").isIntegralNumber()) {
                throw JsonMappingException.from(parser,
                        "a known distinct count requires an integer count");
            }
            return new DistinctCount(kind, node.get("count").longValue());
        }
    }
}
