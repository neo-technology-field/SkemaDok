package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.SchemaDocument;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Explicit version-1 conversion rules, including the literal fixtures and acceptance cases
 * V01, V07-V13.
 */
class SchemaV1ReaderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final SchemaJson codec = new SchemaJson();
    private final SchemaV1Reader reader = new SchemaV1Reader();

    @Test
    void v01LegacyFixtureConvertsToTheLiteralCurrentFixture() throws Exception {
        var document = read(fixture("legacy-v1-complete.json"));
        var encoded = codec.serialise(codec.encode(document));

        assertEquals(canonical(fixture("current-v2-complete.json")), canonical(encoded));
    }

    @Test
    void v01PersonGenerationFactsComeFromTheFixture() throws Exception {
        var person = read(fixture("legacy-v1-complete.json")).nodeLabels().get("Person");

        assertEquals(6, person.statistics().nodeCount());
        assertEquals(List.of("Employee", "VIP"), person.statistics().coLabels());
        assertEquals(2, person.properties().get("source").statistics().distinctCount().count());
        assertEquals(4, person.properties().get("external").statistics().distinctCount().count());
        assertEquals(6, person.statistics().nodeCount());
    }

    @Test
    void v07ReversedGroupMembersAttachWithoutChangingRootMemberOrder() throws Exception {
        var document = read(fixture("legacy-v1-complete.json"));
        var constraint = document.constraints().get("person_ref");

        assertEquals(List.of("source", "external"), constraint.properties());
        assertEquals(6L, constraint.statistics().tupleDistinctCount());
    }

    @Test
    void v08GroupWithoutMatchingRootConstraintNamesTheLabelAndMembers() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 2, "compositeGroups":
                   [{"properties": ["source", "external"], "kind": "NODE_PROPERTY_UNIQUENESS",
                     "tupleDistinctCount": 2}]}],
                 "constraints": []}
                """;

        var failure = assertThrows(SchemaFormatException.class, () -> read(legacy));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/compositeGroups/0"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("Person"), failure.getMessage());
        assertTrue(failure.getMessage().contains("source"), failure.getMessage());
    }

    @Test
    void v08ContradictoryTupleCountsFailAtTheGroupPointer() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [
                   {"name": "Person", "nodeCount": 2, "compositeGroups":
                     [{"properties": ["source", "external"], "kind": "NODE_PROPERTY_UNIQUENESS",
                       "tupleDistinctCount": 6}]},
                   {"name": "Employee", "nodeCount": 2, "compositeGroups":
                     [{"properties": ["external", "source"], "kind": "NODE_PROPERTY_UNIQUENESS",
                       "tupleDistinctCount": 7}]}],
                 "constraints": [{"name": "ref", "type": "UNIQUENESS", "entityType": "node",
                   "labelsOrTypes": ["Person", "Employee"], "properties": ["source", "external"]}]}
                """;

        var failure = assertThrows(SchemaFormatException.class, () -> read(legacy));

        assertTrue(failure.getMessage().contains("/nodeLabels/1/compositeGroups/0"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("6"), failure.getMessage());
        assertTrue(failure.getMessage().contains("7"), failure.getMessage());
    }

    @Test
    void v08EqualRepeatedCountsAreAccepted() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [
                   {"name": "Person", "nodeCount": 2, "compositeGroups":
                     [{"properties": ["source", "external"], "kind": "NODE_PROPERTY_UNIQUENESS",
                       "tupleDistinctCount": 6}]},
                   {"name": "Employee", "nodeCount": 2, "compositeGroups":
                     [{"properties": ["external", "source"], "kind": "NODE_PROPERTY_UNIQUENESS",
                       "tupleDistinctCount": 6}]}],
                 "constraints": [{"name": "ref", "type": "UNIQUENESS", "entityType": "node",
                   "labelsOrTypes": ["Person", "Employee"], "properties": ["source", "external"]}]}
                """;

        var constraint = read(legacy).constraints().get("ref");

        assertEquals(6L, constraint.statistics().tupleDistinctCount());
        assertEquals(List.of("source", "external"), constraint.properties());
    }

    @Test
    void v09MissingCountWithFalseOrNullCappedIsUnknown() throws Exception {
        assertEquals(DistinctCount.unknown(), distinctCount("""
                {"name": "p"}"""));
        assertEquals(DistinctCount.unknown(), distinctCount("""
                {"name": "p", "distinctValueCountCapped": null}"""));
        assertEquals(DistinctCount.unknown(), distinctCount("""
                {"name": "p", "distinctValueCountCapped": false}"""));
    }

    @Test
    void v09CountWithAbsentOrFalseCappedIsExact() throws Exception {
        assertEquals(DistinctCount.exact(0), distinctCount("""
                {"name": "p", "distinctValueCount": 0}"""));
        assertEquals(DistinctCount.exact(3), distinctCount("""
                {"name": "p", "distinctValueCount": 3, "distinctValueCountCapped": false}"""));
    }

    @Test
    void v09CountWithTrueCappedIsALowerBound() throws Exception {
        assertEquals(DistinctCount.lowerBound(3), distinctCount("""
                {"name": "p", "distinctValueCount": 3, "distinctValueCountCapped": true}"""));
    }

    @Test
    void v09MissingCountWithTrueCappedFailsAtTheCountField() {
        var failure = assertThrows(SchemaFormatException.class, () -> distinctCount("""
                {"name": "p", "distinctValueCountCapped": true}"""));

        assertTrue(failure.getMessage().contains(
                "/nodeLabels/0/properties/0/distinctValueCount"), failure.getMessage());
        assertTrue(failure.getMessage().contains("absent"), failure.getMessage());
    }

    @Test
    void v09InvalidCountShapesFailAtTheCountField() {
        for (var count : List.of("-1", "1.5", "true", "\"3\"")) {
            var failure = assertThrows(SchemaFormatException.class,
                    () -> distinctCount("""
                            {"name": "p", "distinctValueCount": %s}""".formatted(count)),
                    count);
            assertTrue(failure.getMessage().contains(
                    "/nodeLabels/0/properties/0/distinctValueCount"), failure.getMessage());
        }
    }

    @Test
    void v09NonBooleanCappedFieldFailsAtItsField() {
        var failure = assertThrows(SchemaFormatException.class, () -> distinctCount("""
                {"name": "p", "distinctValueCount": 1, "distinctValueCountCapped": "yes"}"""));

        assertTrue(failure.getMessage().contains(
                "/nodeLabels/0/properties/0/distinctValueCountCapped"), failure.getMessage());
    }

    @Test
    void v10UnknownPropertyAndConstraintTypesSurviveSaveAndReload() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Metric", "nodeCount": 1,
                   "properties": [{"name": "size", "types": ["FUTURE_TYPE"]}]}],
                 "constraints": [{"name": "future", "type": "FUTURE_CONSTRAINT",
                   "entityType": "node", "labelsOrTypes": ["Metric"], "properties": ["size"]}]}
                """;
        var migrated = read(legacy);
        var reloaded = codec.decodeCurrent(codec.parse(stream(
                codec.serialise(codec.encode(migrated)))));

        assertEquals(List.of("FUTURE_TYPE"), reloaded.nodeLabels().get("Metric")
                .properties().get("size").statistics().types());
        assertEquals("FUTURE_CONSTRAINT", reloaded.constraints().get("future").type());
        assertTrue(reloaded.constraints().get("future").kind().isEmpty());
    }

    @Test
    void v11RemovedStateAndNonDefaultLayoutSurviveExactly() throws Exception {
        var legacy = fixture("legacy-v1-complete.json").replace(
                "\"displayProperties\": [\"badge\"]",
                "\"displayProperties\": [\"badge\"], \"removed\": true");
        var document = read(legacy);

        assertTrue(document.nodeLabels().get("Employee").removed());
        var layout = document.views().getFirst().getLayout();
        assertEquals(0.75, layout.getZoom());
        assertEquals(12.0, layout.getPanX());
        assertEquals(-8.0, layout.getPanY());
        assertEquals("boxes", layout.getHierarchyMode());
        assertEquals("LR", layout.getRouteDirection());
        assertEquals(100.0, layout.getNodes().get("Person").x());
        assertEquals(180.0,
                layout.getEdgeWaypoints().get("KNOWS_--Person--Person").getFirst().y());
        assertEquals(List.of("Person", "Employee", "VIP"),
                document.views().getFirst().getLabels());
    }

    @Test
    void explicitlyClearedClassificationAndAnnotationsSurviveMigration() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 1, "role": "ENTITY",
                   "extends": null, "taggedEntities": [], "description": "", "dataSource": "",
                   "displayProperties": []}],
                 "relationshipTypes": [{"name": "KNOWS", "count": 0,
                   "description": "", "dataSource": "", "displayProperties": []}]}
                """;

        var document = read(legacy);
        var label = document.nodeLabels().get("Person");
        var relationship = document.relationshipTypes().get("KNOWS");

        assertEquals(LabelRole.ENTITY, label.classification().role());
        assertNull(label.classification().parent());
        assertTrue(label.classification().taggedEntities().isEmpty());
        assertEquals("", label.annotations().description());
        assertEquals("", label.annotations().dataSource());
        assertEquals("", relationship.annotations().description());
        assertEquals("", relationship.annotations().dataSource());
        assertTrue(relationship.display().properties().isEmpty());
    }

    @Test
    void i4DuplicateCoLabelsBecomeAFormatErrorWithPointerAndCause() {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 1,
                   "coLabels": ["A", "A"]}]}
                """;

        var failure = assertThrows(SchemaFormatException.class, () -> read(legacy));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/coLabels"),
                failure.getMessage());
        assertTrue(failure.getCause() instanceof IllegalArgumentException,
                "The domain failure must be retained as the cause");
    }

    @Test
    void i4DuplicateConstraintNamesBecomeAFormatErrorWithPointerAndCause() {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "constraints": [
                   {"name": "c", "type": "UNIQUENESS", "entityType": "node",
                     "labelsOrTypes": ["Person"], "properties": ["source"]},
                   {"name": "c", "type": "UNIQUENESS", "entityType": "node",
                     "labelsOrTypes": ["Employee"], "properties": ["badge"]}]}
                """;

        var failure = assertThrows(SchemaFormatException.class, () -> read(legacy));

        assertTrue(failure.getMessage().contains("/constraints"), failure.getMessage());
        assertTrue(failure.getCause() instanceof IllegalArgumentException,
                "The domain failure must be retained as the cause");
    }

    @Test
    void v12UnknownMeaningfulLegacyFieldFailsAtItsPointer() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 1, "nickname": "P"}]}
                """;

        var failure = assertThrows(SchemaFormatException.class, () -> read(legacy));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/nickname"), failure.getMessage());
        assertTrue(failure.getMessage().contains("unknown"), failure.getMessage());
    }

    @Test
    void v12DerivedRelationshipFlagsAloneAreIgnored() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "relationshipTypes": [{"name": "KNOWS", "count": 1,
                   "parameterized": true, "isParameterized": true, "displayName": "KNOWS"}]}
                """;

        var relationship = read(legacy).relationshipTypes().get("KNOWS");

        assertFalse(relationship.parameterised());
        assertNull(relationship.pattern());
        assertEquals("KNOWS", relationship.displayName());
    }

    @Test
    void v13LookupIndexWithoutNamesOrPropertiesMigratesToEmptyLists() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "indexes": [{"name": "lookup", "type": "LOOKUP", "entityType": "NODE",
                   "labelsOrTypes": null}]}
                """;

        var index = read(legacy).indexes().getFirst();

        assertEquals("lookup", index.name());
        assertEquals("LOOKUP", index.type());
        assertEquals(com.neo4j.skemadok.model.EntityKind.NODE, index.target().kind());
        assertTrue(index.target().names().isEmpty());
        assertTrue(index.properties().isEmpty());
        assertEquals("", index.state());
        assertEquals(0, index.readCount());
        assertEquals("", index.indexConfig());
    }

    @Test
    void roleAbsentMeansEntityWhileExplicitNullIsAnError() throws Exception {
        var absent = read("""
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 1}]}
                """);
        assertEquals(LabelRole.ENTITY, absent.nodeLabels().get("Person").classification().role());

        var failure = assertThrows(SchemaFormatException.class, () -> read("""
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 1, "role": null}]}
                """));
        assertTrue(failure.getMessage().contains("/nodeLabels/0/role"), failure.getMessage());
    }

    @Test
    void parameterNamesDefaultToTheirPositionWhenMissingOrBlank() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "relationshipTypes": [{"name": "REL_", "count": 2,
                   "typeParameters": [{"position": 0}, {"position": 1, "name": "  "},
                     {"position": 2, "name": "day", "description": "Day"}],
                   "instances": ["REL_A_B_C"]}]}
                """;

        var parameters = read(legacy).relationshipTypes().get("REL_").pattern().parameters();

        assertEquals("v1", parameters.get(0).annotations().name());
        assertEquals("v2", parameters.get(1).annotations().name());
        assertEquals("day", parameters.get(2).annotations().name());
        assertEquals("Day", parameters.get(2).annotations().description());
        assertEquals("REL_{v1}_{v2}_{day}",
                read(legacy).relationshipTypes().get("REL_").displayName());
    }

    @Test
    void i3EmptyParameterExampleSurvivesLegacyAndCurrentRoundTrips() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "relationshipTypes": [{"name": "REL_", "count": 2,
                   "typeParameters": [{"position": 0, "name": "slot",
                     "exampleValues": ["", "X"]}],
                   "instances": ["REL__A", "REL_X_A"]}]}
                """;
        var migrated = read(legacy);
        var reloaded = codec.decodeCurrent(codec.parse(stream(
                codec.serialise(codec.encode(migrated)))));

        assertEquals(List.of("", "X"), migrated.relationshipTypes().get("REL_")
                .pattern().parameters().getFirst().exampleValues());
        assertEquals(List.of("", "X"), reloaded.relationshipTypes().get("REL_")
                .pattern().parameters().getFirst().exampleValues());
    }

    @Test
    void instancesWithoutParametersAreAFormatError() {
        var failure = assertThrows(SchemaFormatException.class, () -> read("""
                {"$schema": "skemadok/1.0",
                 "relationshipTypes": [{"name": "REL", "count": 1,
                   "instances": ["REL_A"]}]}
                """));

        assertTrue(failure.getMessage().contains("/relationshipTypes/0/instances"),
                failure.getMessage());
    }

    @Test
    void emptyParameterListIsAFormatError() {
        var failure = assertThrows(SchemaFormatException.class, () -> read("""
                {"$schema": "skemadok/1.0",
                 "relationshipTypes": [{"name": "REL_", "count": 1,
                   "typeParameters": [], "instances": ["REL_A"]}]}
                """));

        assertTrue(failure.getMessage().contains("/relationshipTypes/0/typeParameters"),
                failure.getMessage());
    }

    @Test
    void compositeGroupNeedsAtLeastTwoDistinctMembers() {
        var failure = assertThrows(SchemaFormatException.class, () -> read("""
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 1, "compositeGroups":
                   [{"properties": ["source", "source"], "kind": "NODE_PROPERTY_UNIQUENESS"}]}],
                 "constraints": [{"name": "ref", "type": "UNIQUENESS", "entityType": "node",
                   "labelsOrTypes": ["Person"], "properties": ["external", "source"]}]}
                """));

        assertTrue(failure.getMessage().contains("/nodeLabels/0/compositeGroups/0/properties"),
                failure.getMessage());
    }

    @Test
    void requiredLegacyIdentityAndCountFieldsAreEnforced() {
        var missingName = assertThrows(SchemaFormatException.class, () -> read("""
                {"$schema": "skemadok/1.0", "nodeLabels": [{"nodeCount": 1}]}
                """));
        assertTrue(missingName.getMessage().contains("/nodeLabels/0/name"),
                missingName.getMessage());

        var missingCount = assertThrows(SchemaFormatException.class, () -> read("""
                {"$schema": "skemadok/1.0",
                 "relationshipTypes": [{"name": "KNOWS"}]}
                """));
        assertTrue(missingCount.getMessage().contains("/relationshipTypes/0/count"),
                missingCount.getMessage());
    }

    @Test
    void legacyTimestampsRemainNullWhenAbsent() throws Exception {
        var document = read("""
                {"$schema": "skemadok/1.0"}
                """);

        assertNull(document.capturedAt());
        assertNull(document.lastEditedAt());
        assertEquals("", document.database().address());
    }

    @Test
    void unknownTypeStringsArePreservedAsSupplied() throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Metric", "nodeCount": 1,
                   "properties": [{"name": "size", "types": ["SIZE"]}]}]}
                """;

        var document = read(legacy);
        Property property = document.nodeLabels().get("Metric").properties().get("size");

        assertEquals(List.of("SIZE"), property.statistics().types());
        assertEquals("", property.annotations().description());
    }

    @Test
    void readingAVersionTwoTreeThroughTheLegacyReaderIsAnError() throws Exception {
        var current = codec.parse(stream(fixture("current-v2-complete.json")));

        var failure = assertThrows(SchemaFormatException.class, () -> reader.read(current));

        assertTrue(failure.getMessage().contains("/$schema"), failure.getMessage());
    }

    private DistinctCount distinctCount(String propertyJson) throws Exception {
        var legacy = """
                {"$schema": "skemadok/1.0",
                 "nodeLabels": [{"name": "Person", "nodeCount": 1, "properties": [%s]}]}
                """.formatted(propertyJson);
        return read(legacy).nodeLabels().get("Person").properties().get("p")
                .statistics().distinctCount();
    }

    private SchemaDocument read(String legacyJson) throws Exception {
        return reader.read(codec.parse(stream(legacyJson)));
    }

    private static String fixture(String name) throws Exception {
        try (var input = SchemaV1ReaderTest.class.getResourceAsStream("/schemafile/" + name)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    private static JsonNode canonical(String json) throws Exception {
        return JSON.readTree(json);
    }
}
