package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.model.CanvasLayout;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.NodePosition;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.ViewDefinition;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Current codec rules: exactly the section-3 keys and types, strict duplicate keys, no scalar
 * coercion and no missing-field defaults. Acceptance cases V03, V05 (parse), S05 and M06.
 */
class SchemaJsonTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final SchemaJson codec = new SchemaJson();

    @Test
    void v03CurrentFixtureSurvivesARoundTrip() throws Exception {
        var source = fixture("current-v2-complete.json");
        var document = codec.decodeCurrent(codec.parse(stream(source)));
        var encoded = codec.serialise(codec.encode(document));

        assertEquals(canonical(source), canonical(encoded));
    }

    @Test
    void encodingEmitsEveryRequiredKeyIncludingNullAndEmpty() throws Exception {
        var document = new SchemaDocument(
                null,
                null,
                new DatabaseMetadata("", "", ""),
                NodeLabels.empty(),
                RelationshipTypes.empty(),
                Constraints.empty(),
                List.of(),
                List.of());

        var encoded = codec.encode(document);

        assertEquals("skemadok/2.0", encoded.get("$schema").textValue());
        assertTrue(encoded.get("capturedAt").isNull());
        assertTrue(encoded.get("lastEditedAt").isNull());
        assertTrue(encoded.get("nodeLabels").isArray());
        assertTrue(encoded.get("relationshipTypes").isArray());
        assertTrue(encoded.get("constraints").isArray());
        assertTrue(encoded.get("indexes").isArray());
        assertTrue(encoded.get("views").isArray());
        assertTrue(encoded.get("database").has("address"));
        assertTrue(encoded.get("database").has("name"));
        assertTrue(encoded.get("database").has("version"));
    }

    @Test
    void missingCurrentCountFailsWithItsPointerRatherThanBecomingZero() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/nodeLabels/0/statistics")).remove("nodeCount");

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/statistics/nodeCount"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("required"), failure.getMessage());
    }

    @Test
    void decimalCountIsAFormatErrorNotARoundedInteger() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/nodeLabels/0/statistics")).put("nodeCount", 2.5);

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/statistics/nodeCount"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("integer"), failure.getMessage());
    }

    @Test
    void numericStringCountIsAFormatErrorNotACoercedNumber() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/nodeLabels/0/statistics")).put("nodeCount", "2");

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/statistics/nodeCount"),
                failure.getMessage());
    }

    @Test
    void unknownCurrentFieldFailsAtTheOffendingPointer() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/nodeLabels/0/annotations")).put("unexpected", "value");

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/annotations/unexpected"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("unknown"), failure.getMessage());
    }

    @Test
    void unknownFieldInAViewOrLayoutFailsAtItsPointer() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/views/0/layout")).put("extra", true);

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains("/views/0/layout/extra"), failure.getMessage());
    }

    @Test
    void unknownDistinctCountCarryingACountIsRejected() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/nodeLabels/0/properties/0/statistics/distinctCount"))
                .put("kind", "UNKNOWN");

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains(
                "/nodeLabels/0/properties/0/statistics/distinctCount/count"), failure.getMessage());
        assertTrue(failure.getMessage().contains("forbidden"), failure.getMessage());
    }

    @Test
    void unknownDistinctCountKindIsRejected() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/nodeLabels/0/properties/0/statistics/distinctCount"))
                .put("kind", "APPROXIMATE");

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains(
                "/nodeLabels/0/properties/0/statistics/distinctCount/kind"), failure.getMessage());
    }

    @Test
    void unknownLabelRoleIsRejected() throws Exception {
        var tree = currentTree();
        ((ObjectNode) tree.at("/nodeLabels/0/classification")).put("role", "SPECIAL");

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/classification/role"),
                failure.getMessage());
    }

    @Test
    void decodingDoesNotMutateTheSuppliedTree() throws Exception {
        var tree = currentTree();
        var before = tree.toString();

        codec.decodeCurrent(tree);

        assertEquals(before, tree.toString());
    }

    @Test
    void v05DuplicateObjectKeysFailDuringParse() {
        var duplicate = """
                {"$schema": "skemadok/2.0", "$schema": "skemadok/1.0"}
                """;

        assertThrows(Exception.class,
                () -> codec.parse(stream(duplicate)));
        var duplicateNested = """
                {"$schema": "skemadok/2.0", "nodeLabels": [{"name": "Person",
                 "classification": {"role": "ENTITY", "role": "TAG"}}]}
                """;
        assertThrows(Exception.class, () -> codec.parse(stream(duplicateNested)));
    }

    @Test
    void parseRequiresAnObjectRoot() {
        assertThrows(SchemaFormatException.class, () -> codec.parse(stream("[]")));
    }

    @Test
    void currentEnvelopeVersionIsRequiredExactly() throws Exception {
        var tree = currentTree();
        tree.put("$schema", "skemadok/9.0");

        var failure = assertThrows(SchemaFormatException.class, () -> codec.decodeCurrent(tree));

        assertTrue(failure.getMessage().contains("/$schema"), failure.getMessage());
        assertTrue(failure.getMessage().contains("skemadok/9.0"), failure.getMessage());
    }

    @Test
    void encodeRejectsAnInvalidViewBeforeTouchingAFile() {
        var view = new ViewDefinition(" ");
        var document = documentWith(view);

        var failure = assertThrows(SchemaFormatException.class, () -> codec.encode(document));

        assertTrue(failure.getMessage().contains("/views/0/name"), failure.getMessage());
    }

    @Test
    void i2EncodeRejectsNullViewMembershipAtTheOffendingPointer() {
        var view = new ViewDefinition("People")
                .withLabels(java.util.Arrays.asList("Person", null));
        var labelsFailure = assertThrows(SchemaFormatException.class,
                () -> codec.encode(documentWith(view)));
        assertTrue(labelsFailure.getMessage().contains("/views/0/labels/1"),
                labelsFailure.getMessage());

        var relationships = new ViewDefinition("People")
                .withRelationshipTypes(java.util.Arrays.asList("KNOWS", null));
        var relationshipsFailure = assertThrows(SchemaFormatException.class,
                () -> codec.encode(documentWith(relationships)));
        assertTrue(relationshipsFailure.getMessage()
                        .contains("/views/0/relationshipTypes/1"),
                relationshipsFailure.getMessage());
    }

    @Test
    void i3CurrentParameterExamplesAllowAnEmptySegment() throws Exception {
        var source = """
                {"$schema": "skemadok/2.0", "capturedAt": null, "lastEditedAt": null,
                 "database": {"address": "", "name": "", "version": ""},
                 "nodeLabels": [], "constraints": [], "indexes": [], "views": [],
                 "relationshipTypes": [{"name": "REL_", "properties": [],
                   "statistics": {"count": 1, "connections": []},
                   "pattern": {"parameters": [{"position": 0,
                     "exampleValues": ["", "X"],
                     "annotations": {"name": "slot", "description": ""}}],
                     "instances": ["REL__A"]},
                   "annotations": {"description": "", "dataSource": ""},
                   "display": {"properties": []}, "removed": false}]}
                """;

        var document = codec.decodeCurrent(codec.parse(stream(source)));
        var reloaded = codec.decodeCurrent(codec.parse(stream(
                codec.serialise(codec.encode(document)))));

        assertEquals(List.of("", "X"), reloaded.relationshipTypes().get("REL_")
                .pattern().parameters().getFirst().exampleValues());
    }

    @Test
    void encodeRejectsAnInvalidViewport() {
        var layout = new CanvasLayout().withZoom(0.0);
        var view = new ViewDefinition("People").withLayout(layout);
        var document = documentWith(view);

        var failure = assertThrows(SchemaFormatException.class, () -> codec.encode(document));

        assertTrue(failure.getMessage().contains("/views/0/layout/zoom"), failure.getMessage());
    }

    @Test
    void encodeRejectsANullWaypointListAtTheOffendingPointer() {
        Map<String, List<NodePosition>> waypoints = new LinkedHashMap<>();
        waypoints.put("KNOWS--Person--Person", null);
        var layout = new CanvasLayout().withEdgeWaypoints(waypoints);
        var view = new ViewDefinition("People").withLayout(layout);

        var failure = assertThrows(SchemaFormatException.class,
                () -> codec.encode(documentWith(view)));

        assertTrue(failure.getMessage().contains(
                "/views/0/layout/edgeWaypoints/KNOWS--Person--Person"), failure.getMessage());
        assertTrue(failure.getMessage().contains("waypoint list must not be null"),
                failure.getMessage());
    }

    @Test
    void m06MutatingInputLabelsAfterConstructionDoesNotChangeEncodedJson() throws Exception {
        var labels = new ArrayList<>(List.of("Person"));
        var view = new ViewDefinition("People").withLabels(labels);
        var document = documentWith(view);
        var before = codec.serialise(codec.encode(document));

        labels.add("Employee");

        assertEquals(before, codec.serialise(codec.encode(document)));
    }

    @Test
    void viewDefaultsAreOptionalOnReadAndOmittedOnWrite() throws Exception {
        var source = """
                {"$schema": "skemadok/2.0", "capturedAt": null, "lastEditedAt": null,
                 "database": {"address": "", "name": "", "version": ""},
                 "nodeLabels": [], "relationshipTypes": [], "constraints": [], "indexes": [],
                 "views": [{"name": "Bare", "layout": {}}]}
                """;
        var document = codec.decodeCurrent(codec.parse(stream(source)));

        var view = document.views().getFirst();
        assertEquals("", view.getDescription());
        assertTrue(view.getLabels().isEmpty());
        assertNotNull(view.getLayout());
        assertEquals(1.0, view.getLayout().getZoom());

        var encoded = codec.encode(document);
        var encodedView = encoded.at("/views/0");
        assertEquals("Bare", encodedView.get("name").textValue());
        assertTrue(encodedView.get("layout").isEmpty(), encodedView.get("layout").toString());
    }

    private ObjectNode currentTree() throws Exception {
        return codec.parse(stream(fixture("current-v2-complete.json")));
    }

    private static SchemaDocument documentWith(ViewDefinition view) {
        return new SchemaDocument(
                Instant.EPOCH,
                null,
                new DatabaseMetadata("bolt://example.invalid:7687", "sample", "5.26.0"),
                NodeLabels.empty(),
                RelationshipTypes.empty(),
                Constraints.empty(),
                List.of(),
                List.of(view));
    }

    private static String fixture(String name) throws Exception {
        try (var input = SchemaJsonTest.class.getResourceAsStream("/schemafile/" + name)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    private static com.fasterxml.jackson.databind.JsonNode canonical(String json) throws Exception {
        return JSON.readTree(json);
    }

}
