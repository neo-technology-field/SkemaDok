package com.neo4j.skemadok.merge;

import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.CanvasLayout;
import com.neo4j.skemadok.model.Connection;
import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.ConstraintStatistics;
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
import com.neo4j.skemadok.model.NodePosition;
import com.neo4j.skemadok.model.ParameterAnnotations;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.RelationshipDisplay;
import com.neo4j.skemadok.model.RelationshipPattern;
import com.neo4j.skemadok.model.RelationshipStatistics;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.SchemaIndex;
import com.neo4j.skemadok.model.TypeParameter;
import com.neo4j.skemadok.model.ViewDefinition;
import com.neo4j.skemadok.schemafile.SchemaJson;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the immutable current-model merge. No database connection is required.
 */
class SchemaMergerTest {

    private final SchemaMerger merger = new SchemaMerger();

    // document-level fields

    @Test
    void structuralHeaderFieldsComeFromIncoming() {
        var merged = merger.merge(doc("bolt://old", "old-db", "4.4.0"),
                doc("bolt://new", "new-db", "5.26.0"));

        assertEquals("bolt://new", merged.database().address());
        assertEquals("new-db", merged.database().name());
        assertEquals("5.26.0", merged.database().version());
    }

    @Test
    void capturedAtComesFromIncomingAndEditTimeFromExisting() {
        var captured = Instant.parse("2026-02-01T10:00:00Z");
        var edited = Instant.parse("2026-01-01T10:00:00Z");
        var existing = new SchemaDocument(null, edited, database("", "", ""),
                NodeLabels.empty(), RelationshipTypes.empty(), Constraints.empty(), List.of(), List.of());
        var incoming = new SchemaDocument(captured, null, database("", "", ""),
                NodeLabels.empty(), RelationshipTypes.empty(), Constraints.empty(), List.of(), List.of());

        var merged = merger.merge(existing, incoming);

        assertEquals(captured, merged.capturedAt());
        assertEquals(edited, merged.lastEditedAt());
    }

    @Test
    void indexesAndConstraintsAreAlwaysReplacedByIncoming() {
        var existing = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.empty(), RelationshipTypes.empty(),
                Constraints.of(List.of(constraint("old_con", "A", "id"))), List.of(), List.of());
        var incoming = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.empty(), RelationshipTypes.empty(), Constraints.empty(),
                List.of(new SchemaIndex("new_idx", "RANGE",
                        new EntityTarget(EntityKind.NODE, List.of("B")), List.of("id"),
                        "ONLINE", 0L, "")), List.of());

        var merged = merger.merge(existing, incoming);

        assertEquals(1, merged.indexes().size());
        assertEquals("new_idx", merged.indexes().getFirst().name());
        assertTrue(merged.constraints().isEmpty());
    }

    @Test
    void viewsAreAlwaysPreservedFromExisting() {
        var view = new ViewDefinition("HR");
        var existing = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.empty(), RelationshipTypes.empty(), Constraints.empty(), List.of(),
                List.of(view));

        var merged = merger.merge(existing, doc());

        assertEquals(1, merged.views().size());
        assertEquals("HR", merged.views().getFirst().getName());
    }

    // label merging

    @Test
    void newLabelFromIncomingIsAdded() {
        var merged = merger.merge(doc(), docWithLabels(label("Person", 100)));
        assertEquals(1, merged.nodeLabels().size());
        assertEquals("Person", merged.nodeLabels().values().getFirst().name());
    }

    @Test
    void labelNodeCountIsUpdatedFromIncoming() {
        var old = label("Person", 100).withAnnotations(new Annotations("important", ""));
        var merged = merger.merge(docWithLabels(old), docWithLabels(label("Person", 9999)));
        var person = merged.nodeLabels().get("Person");
        assertEquals(9999, person.statistics().nodeCount());
        assertEquals("important", person.annotations().description());
    }

    @Test
    void labelAnnotationsArePreservedAcrossMerge() {
        var old = label("Person", 100).withAnnotations(new Annotations("main entity", "CRM"));
        var person = merger.merge(docWithLabels(old), docWithLabels(label("Person", 200)))
                .nodeLabels().get("Person");
        assertEquals("main entity", person.annotations().description());
        assertEquals("CRM", person.annotations().dataSource());
    }

    @Test
    void removedLabelIsFlaggedWhenAbsentFromIncoming() {
        var merged = merger.merge(docWithLabels(label("Person", 100)), doc());
        assertTrue(merged.nodeLabels().get("Person").removed());
    }

    @Test
    void previouslyRemovedLabelIsPreservedInSubsequentMerge() {
        var step1 = merger.merge(docWithLabels(label("Person", 100)), doc());
        var step2 = merger.merge(step1, doc());
        assertEquals(1, step2.nodeLabels().size());
        assertTrue(step2.nodeLabels().get("Person").removed());
    }

    @Test
    void removedLabelComesBackWhenPresentInIncoming() {
        var removed = label("Person", 50).withRemoved(true)
                .withAnnotations(new Annotations("comes back", ""));
        var person = merger.merge(docWithLabels(removed), docWithLabels(label("Person", 200)))
                .nodeLabels().get("Person");
        assertFalse(person.removed());
        assertEquals(200, person.statistics().nodeCount());
        assertEquals("comes back", person.annotations().description());
    }

    @Test
    void propertyStatisticsComeFromIncoming() {
        var old = labelWithProperties("Person", 100,
                property("status", "String", true, DistinctCount.exact(7), "", ""));
        var incoming = labelWithProperties("Person", 200,
                property("status", "String", false, DistinctCount.lowerBound(42), "inferred", ""));

        var merged = merger.merge(docWithLabels(old), docWithLabels(incoming))
                .nodeLabels().get("Person").properties().get("status");

        assertEquals(List.of("String"), merged.statistics().types());
        assertEquals(DistinctCount.lowerBound(42), merged.statistics().distinctCount());
        assertFalse(merged.statistics().nullable());
        assertEquals("", merged.annotations().description());
    }

    @Test
    void constraintsComeFromIncomingWithTheirTupleCount() {
        var old = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.of(List.of(label("Listing", 10))), RelationshipTypes.empty(),
                Constraints.of(List.of(compositeConstraint("old", "Listing", 10L, "src", "ext"))),
                List.of(), List.of());
        var incoming = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.of(List.of(label("Listing", 20))), RelationshipTypes.empty(),
                Constraints.of(List.of(compositeConstraint("new", "Listing", 20L, "ext", "src"))),
                List.of(), List.of());

        var merged = merger.merge(old, incoming);

        assertEquals(List.of("new"), merged.constraints().values().stream()
                .map(ConstraintDefinition::name).toList());
        assertEquals(List.of("ext", "src"), merged.constraints().get("new").properties());
        assertEquals(20L, merged.constraints().get("new").statistics()
                .tupleDistinctCount().longValue());
    }

    // classification merge

    @Test
    void preservesEntityChoiceAndClearedClassificationFields() {
        var old = label("Employee", 10).withClassification(
                new LabelClassification(LabelRole.ENTITY, null, List.of()));
        var fresh = label("Employee", 20).withClassification(
                new LabelClassification(LabelRole.HIERARCHY, "Person", List.of("Person")));

        var result = merger.merge(docWithLabels(old), docWithLabels(fresh)).nodeLabels().get("Employee");

        assertEquals(LabelRole.ENTITY, result.classification().role());
        assertNull(result.classification().parent());
        assertTrue(result.classification().taggedEntities().isEmpty());
        assertEquals(20, result.statistics().nodeCount());
    }

    @Test
    void preservesHierarchyChoiceAndParentAgainstIncomingInference() {
        var old = label("Employee", 10).withClassification(
                new LabelClassification(LabelRole.HIERARCHY, "Person", List.of()));
        var fresh = label("Employee", 20).withClassification(
                new LabelClassification(LabelRole.ENTITY, null, List.of()));

        var result = merger.merge(docWithLabels(old), docWithLabels(fresh)).nodeLabels().get("Employee");

        assertEquals(LabelRole.HIERARCHY, result.classification().role());
        assertEquals("Person", result.classification().parent());
        assertEquals(20, result.statistics().nodeCount());
    }

    @Test
    void preservesTagChoiceAndHostsAgainstIncomingInference() {
        var old = label("Author", 10).withClassification(
                new LabelClassification(LabelRole.TAG, null, List.of("Book", "Article")));
        var fresh = label("Author", 20).withClassification(
                new LabelClassification(LabelRole.HIERARCHY, "Contributor", List.of("Person")));

        var result = merger.merge(docWithLabels(old), docWithLabels(fresh)).nodeLabels().get("Author");

        assertEquals(LabelRole.TAG, result.classification().role());
        assertNull(result.classification().parent());
        assertEquals(List.of("Book", "Article"), result.classification().taggedEntities());
        assertEquals(20, result.statistics().nodeCount());
    }

    @Test
    void newLabelUsesIncomingInference() {
        var inferred = label("Employee", 5).withClassification(
                new LabelClassification(LabelRole.HIERARCHY, "Person", List.of()));

        var merged = merger.merge(docWithLabels(label("Person", 10)),
                docWithLabels(label("Person", 10), inferred));

        assertEquals(LabelRole.HIERARCHY, merged.nodeLabels().get("Employee").classification().role());
        assertEquals("Person", merged.nodeLabels().get("Employee").classification().parent());
    }

    @Test
    void reappearingRemovedLabelRetainsClassification() {
        var removed = label("Employee", 10).withRemoved(true).withClassification(
                new LabelClassification(LabelRole.HIERARCHY, "Person", List.of()));
        var fresh = label("Employee", 99).withClassification(
                new LabelClassification(LabelRole.ENTITY, null, List.of()));

        var employee = merger.merge(docWithLabels(removed), docWithLabels(fresh))
                .nodeLabels().get("Employee");

        assertFalse(employee.removed());
        assertEquals(LabelRole.HIERARCHY, employee.classification().role());
        assertEquals("Person", employee.classification().parent());
        assertEquals(99, employee.statistics().nodeCount());
    }

    @Test
    void twoMergesKeepClassificationTupleTogether() {
        var old = label("Author", 10).withClassification(
                new LabelClassification(LabelRole.TAG, null, List.of("Book")));
        var firstSnapshot = label("Author", 20).withClassification(
                new LabelClassification(LabelRole.HIERARCHY, "Contributor", List.of("Person")));
        var step1 = merger.merge(docWithLabels(old), docWithLabels(firstSnapshot));

        var secondSnapshot = label("Author", 30).withClassification(
                new LabelClassification(LabelRole.HIERARCHY, "Contributor", List.of("Person")));
        var step2 = merger.merge(step1, docWithLabels(secondSnapshot));

        var author = step2.nodeLabels().get("Author");
        assertEquals(LabelRole.TAG, author.classification().role());
        assertNull(author.classification().parent());
        assertEquals(List.of("Book"), author.classification().taggedEntities());
        assertEquals(30, author.statistics().nodeCount());
    }

    // annotation precedence

    @Test
    void clearedLabelAnnotationsAreNotReplacedByIncomingValues() {
        var old = label("Person", 10)
                .withAnnotations(new Annotations("", ""))
                .withDisplay(new LabelDisplay(null, List.of()));
        var fresh = label("Person", 20)
                .withAnnotations(new Annotations("inferred text", "inferred source"))
                .withDisplay(new LabelDisplay("#123456", List.of("name")));

        var person = merger.merge(docWithLabels(old), docWithLabels(fresh)).nodeLabels().get("Person");

        assertEquals("", person.annotations().description());
        assertEquals("", person.annotations().dataSource());
        assertNull(person.display().colour());
        assertTrue(person.display().properties().isEmpty());
    }

    @Test
    void labelColourAnnotationsAndDisplayPropertiesArePreserved() {
        var old = label("Person", 10)
                .withAnnotations(new Annotations("main entity", "CRM"))
                .withDisplay(new LabelDisplay("#0057b8", List.of("name", "email")));

        var person = merger.merge(docWithLabels(old), docWithLabels(label("Person", 20)))
                .nodeLabels().get("Person");

        assertEquals("main entity", person.annotations().description());
        assertEquals("CRM", person.annotations().dataSource());
        assertEquals("#0057b8", person.display().colour());
        assertEquals(List.of("name", "email"), person.display().properties());
    }

    @Test
    void clearedRelTypeAnnotationsAndDisplayPropertiesArePreserved() {
        var old = rel("KNOWS", 10, Properties.empty())
                .withAnnotations(new Annotations("", ""))
                .withDisplay(new RelationshipDisplay(List.of()));
        var fresh = rel("KNOWS", 20, Properties.empty())
                .withAnnotations(new Annotations("inferred text", "inferred source"))
                .withDisplay(new RelationshipDisplay(List.of("since")));

        var knows = merger.merge(docWithRels(old), docWithRels(fresh))
                .relationshipTypes().get("KNOWS");

        assertEquals("", knows.annotations().description());
        assertEquals("", knows.annotations().dataSource());
        assertTrue(knows.display().properties().isEmpty());
    }

    @Test
    void clearedPropertyAnnotationsAreNotReplacedByIncomingValues() {
        var oldProp = property("status", List.of("String"), false, DistinctCount.unknown(), "", "");
        var freshProp = property("status", List.of("String"), true, DistinctCount.unknown(),
                "inferred text", "inferred source");
        var existing = docWithLabels(labelWithProperties("Person", 10, oldProp));
        var incoming = docWithLabels(labelWithProperties("Person", 20, freshProp));

        var merged = merger.merge(existing, incoming).nodeLabels().get("Person")
                .properties().get("status");

        assertEquals("", merged.annotations().description());
        assertEquals("", merged.annotations().dataSource());
        assertTrue(merged.statistics().nullable());
    }

    @Test
    void propertyAnnotationsSurviveWhenThePropertyStillExists() {
        var oldProp = property("status", List.of("String"), false, DistinctCount.unknown(),
                "Lifecycle state", "CRM");
        var freshProp = property("status", List.of("String"), true, DistinctCount.unknown(), "", "");
        var existing = docWithLabels(labelWithProperties("Person", 10, oldProp));
        var incoming = docWithLabels(labelWithProperties("Person", 20, freshProp));

        var merged = merger.merge(existing, incoming).nodeLabels().get("Person")
                .properties().get("status");

        assertEquals("Lifecycle state", merged.annotations().description());
        assertEquals("CRM", merged.annotations().dataSource());
        assertTrue(merged.statistics().nullable());
    }

    // property annotation conflicts

    @Test
    void refusesMergeWhenAnnotatedPropertyDisappearsFromLabel() throws Exception {
        var existing = docWithLabels(labelWithProperties("Person", 10,
                property("jobTitle", "String", true, DistinctCount.unknown(), "Role at the company", "")));
        var incoming = docWithLabels(label("Person", 20));
        var json = new SchemaJson();
        var existingJson = json.encode(existing).toString();
        var incomingJson = json.encode(incoming).toString();

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, incoming));

        assertEquals(1, failure.conflicts().size());
        var conflict = failure.conflicts().getFirst();
        assertEquals("label", conflict.entityKind());
        assertEquals("Person", conflict.entityName());
        assertEquals("jobTitle", conflict.propertyName());
        assertTrue(failure.getMessage().contains("Person"));
        assertTrue(failure.getMessage().contains("jobTitle"));
        assertEquals(existingJson, json.encode(existing).toString());
        assertEquals(incomingJson, json.encode(incoming).toString());
    }

    @Test
    void refusesMergeWhenAnnotatedPropertyDisappearsFromRelationshipType() throws Exception {
        var existing = docWithRels(relWithProperties("WORKS_FOR", 10,
                property("since", "Date", true, DistinctCount.unknown(), "", "HR feed")));
        var incoming = docWithRels(rel("WORKS_FOR", 20, Properties.empty()));
        var json = new SchemaJson();
        var existingJson = json.encode(existing).toString();
        var incomingJson = json.encode(incoming).toString();

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, incoming));

        assertEquals(1, failure.conflicts().size());
        var conflict = failure.conflicts().getFirst();
        assertEquals("relationship type", conflict.entityKind());
        assertEquals("WORKS_FOR", conflict.entityName());
        assertEquals("since", conflict.propertyName());
        assertEquals(existingJson, json.encode(existing).toString());
        assertEquals(incomingJson, json.encode(incoming).toString());
    }

    @Test
    void refusesMergeWhenAnAnnotatedParameterPositionDisappears() throws Exception {
        var existing = docWithRels(parameterisedRel("PROMOTED", "quarter", "2024_Q1", "2024_Q2"));
        var incoming = docWithRels(rel("PROMOTED", 2, Properties.empty()));
        var json = new SchemaJson();
        var existingJson = json.encode(existing).toString();
        var incomingJson = json.encode(incoming).toString();

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, incoming));

        assertEquals(1, failure.conflicts().size());
        var conflict = failure.conflicts().getFirst();
        assertEquals("relationship type", conflict.entityKind());
        assertEquals("PROMOTED", conflict.entityName());
        assertEquals(0, conflict.parameterPosition());
        assertTrue(failure.getMessage().contains("parameter position 0"));
        assertEquals(existingJson, json.encode(existing).toString());
        assertEquals(incomingJson, json.encode(incoming).toString());
    }

    @Test
    void refusesMergeWhenAWhitespaceOnlyPropertyDescriptionWouldDisappear() {
        var existing = docWithLabels(labelWithProperties("Person", 10,
                property("jobTitle", "String", true, DistinctCount.unknown(), " ", "")));

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, docWithLabels(label("Person", 20))));

        assertEquals("jobTitle", failure.conflicts().getFirst().propertyName());
    }

    @Test
    void refusesMergeWhenAWhitespaceOnlyPropertySourceWouldDisappear() {
        var existing = docWithLabels(labelWithProperties("Team", 4,
                property("slug", "String", true, DistinctCount.unknown(), "", "\t")));

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, docWithLabels(label("Team", 5))));

        assertEquals("slug", failure.conflicts().getFirst().propertyName());
    }

    @Test
    void refusesMergeWhenADefaultNamedParameterWithWhitespaceDescriptionBecomesPlain() {
        var existing = docWithRels(defaultParameterisedRel("PROMOTED", "\n", "2024_Q1"));
        var plain = new RelationshipType("PROMOTED", new RelationshipStatistics(2, List.of()),
                Properties.empty(), null, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, docWithRels(plain)));

        assertEquals(0, failure.conflicts().getFirst().parameterPosition());
    }

    @Test
    void emptyPropertyAnnotationsPermitThePropertyToDisappear() {
        var existing = docWithLabels(labelWithProperties("Person", 10,
                property("jobTitle", "String", true, DistinctCount.unknown(), "", "")));

        var person = merger.merge(existing, docWithLabels(label("Person", 20)))
                .nodeLabels().get("Person");

        assertTrue(person.properties().isEmpty());
    }

    @Test
    void emptyDefaultNamedParameterDescriptionPermitsTheFamilyToBecomePlain() {
        var existing = docWithRels(defaultParameterisedRel("PROMOTED", "", "2024_Q1"));
        var plain = new RelationshipType("PROMOTED", new RelationshipStatistics(2, List.of()),
                Properties.empty(), null, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);

        var merged = merger.merge(existing, docWithRels(plain));

        assertNull(merged.relationshipTypes().get("PROMOTED").pattern());
    }

    @Test
    void refusesMergeWhenAnAnnotatedFamilyBecomesPlain() {
        var existing = docWithRels(parameterisedRel("PROMOTED", "quarter", "2024_Q1"));
        var plain = new RelationshipType("PROMOTED", new RelationshipStatistics(2, List.of()),
                Properties.empty(), null, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);

        assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, docWithRels(plain)));
    }

    @Test
    void refusesMergeRatherThanGuessingANewOwnerForAnAnnotation() {
        var existing = docWithLabels(labelWithProperties("Person", 10,
                property("badge", "String", true, DistinctCount.unknown(), "Access badge id", "")));
        var employeeProp = property("badge", "String", true, DistinctCount.unknown(), "", "");
        var incoming = docWithLabels(label("Person", 10),
                labelWithProperties("Employee", 5, employeeProp));

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, incoming));

        assertEquals(List.of("Person"),
                failure.conflicts().stream()
                        .map(MergeConflictException.Conflict::entityName).toList());
    }

    @Test
    void reappearingLabelWithMissingAnnotatedPropertyIsAConflict() {
        var old = labelWithProperties("Person", 10,
                property("jobTitle", "String", true, DistinctCount.unknown(), "Role at the company", ""))
                .withRemoved(true);

        assertThrows(MergeConflictException.class,
                () -> merger.merge(docWithLabels(old), docWithLabels(label("Person", 20))));
    }

    @Test
    void unannotatedRemovedPropertyDoesNotBlockStructuralRefresh() {
        var existing = docWithLabels(labelWithProperties("Person", 10,
                property("legacyFlag", "Boolean", true, DistinctCount.unknown(), "", "")));

        var person = merger.merge(existing, docWithLabels(label("Person", 20)))
                .nodeLabels().get("Person");

        assertTrue(person.properties().isEmpty());
        assertEquals(20, person.statistics().nodeCount());
    }

    @Test
    void annotatedPropertyOnAWhollyRemovedLabelDoesNotBlockTheMerge() {
        var existing = docWithLabels(labelWithProperties("Person", 10,
                property("jobTitle", "String", true, DistinctCount.unknown(), "Role at the company", "")));

        var person = merger.merge(existing, doc()).nodeLabels().get("Person");

        assertTrue(person.removed());
        assertEquals("Role at the company",
                person.properties().get("jobTitle").annotations().description());
    }

    @Test
    void conflictMessageNamesEveryAffectedEntityAndMember() {
        var existing = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.of(List.of(
                        labelWithProperties("Person", 10,
                                property("jobTitle", "String", true, DistinctCount.unknown(), "Role", "")),
                        labelWithProperties("Team", 4,
                                property("slug", "String", true, DistinctCount.unknown(), "", "Wiki")))),
                RelationshipTypes.of(List.of(relWithProperties("WORKS_FOR", 10,
                        property("since", "Date", true, DistinctCount.unknown(), "Start date", "")))),
                Constraints.empty(), List.of(), List.of());
        var incoming = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.of(List.of(label("Person", 10), label("Team", 4))),
                RelationshipTypes.of(List.of(rel("WORKS_FOR", 10, Properties.empty()))),
                Constraints.empty(), List.of(), List.of());

        var failure = assertThrows(MergeConflictException.class,
                () -> merger.merge(existing, incoming));

        assertEquals(3, failure.conflicts().size());
        for (var fragment : List.of("Person", "jobTitle", "Team", "slug", "WORKS_FOR", "since")) {
            assertTrue(failure.getMessage().contains(fragment),
                    () -> "message must name " + fragment);
        }
    }

    // relationship merging

    @Test
    void relTypeCountIsUpdatedFromIncoming() {
        var old = rel("KNOWS", 10, Properties.empty())
                .withAnnotations(new Annotations("social", ""));
        var merged = merger.merge(docWithRels(old),
                docWithRels(rel("KNOWS", 9999, Properties.empty())));
        var knows = merged.relationshipTypes().get("KNOWS");
        assertEquals(9999, knows.statistics().count());
        assertEquals("social", knows.annotations().description());
    }

    @Test
    void parameterExamplesInstancesAndUnannotatedSlotsComeFromIncoming() {
        var old = parameterisedRel("PROMOTED", "quarter", "2024_Q1");
        var incoming = new RelationshipType("PROMOTED",
                new RelationshipStatistics(2, List.of()),
                Properties.empty(),
                new RelationshipPattern(
                        List.of(new TypeParameter(0, List.of("2025_Q1", "2025_Q2"),
                                new ParameterAnnotations("v1", ""))),
                        List.of("PROMOTED_2025_Q1", "PROMOTED_2025_Q2")),
                new Annotations("", ""), new RelationshipDisplay(List.of()), false);

        var promoted = merger.merge(docWithRels(old), docWithRels(incoming))
                .relationshipTypes().get("PROMOTED");

        assertEquals(List.of("2025_Q1", "2025_Q2"),
                promoted.pattern().parameters().getFirst().exampleValues());
        assertEquals(List.of("PROMOTED_2025_Q1", "PROMOTED_2025_Q2"),
                promoted.pattern().instances());
        assertEquals("quarter", promoted.pattern().parameters().getFirst().annotations().name());
    }

    @Test
    void removedRelTypeIsFlaggedWhenAbsentFromIncoming() {
        var merged = merger.merge(docWithRels(rel("KNOWS", 10, Properties.empty())), doc());
        assertTrue(merged.relationshipTypes().get("KNOWS").removed());
    }

    @Test
    void previouslyRemovedRelTypeIsPreservedInSubsequentMerge() {
        var step1 = merger.merge(docWithRels(rel("KNOWS", 10, Properties.empty())), doc());
        var step2 = merger.merge(step1, doc());
        assertEquals(1, step2.relationshipTypes().size());
        assertTrue(step2.relationshipTypes().get("KNOWS").removed());
    }

    // immutable result

    @Test
    void mergeSharesExistingViewsAndCopyWithMethodsLeaveInputsUnchanged() {
        var layout = new CanvasLayout(
                Map.of("Person", new NodePosition(10, 20)),
                Map.of(),
                1.5, 0.0, 0.0, "boxes", null);
        var view = new ViewDefinition("HR", "Human resources", List.of("Person"), List.of(),
                layout);
        var existing = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.of(List.of(label("Person", 10))), RelationshipTypes.empty(),
                Constraints.empty(), List.of(), List.of(view));
        var incoming = new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.of(List.of(label("Person", 20))), RelationshipTypes.empty(),
                Constraints.empty(), List.of(), List.of());

        var merged = merger.merge(existing, incoming);

        assertSame(existing.views().getFirst(), merged.views().getFirst());
        var changed = view.withLayout(layout.withZoom(9.0)).withName("Changed");
        assertEquals("Changed", changed.getName());
        assertEquals(9.0, changed.getLayout().getZoom());
        assertEquals("HR", existing.views().getFirst().getName());
        assertEquals(1.5, existing.views().getFirst().getLayout().getZoom());
        assertEquals("HR", merged.views().getFirst().getName());
        assertEquals(1.5, merged.views().getFirst().getLayout().getZoom());
    }

    // helpers

    private static SchemaDocument doc() {
        return doc("", "", "");
    }

    private static SchemaDocument doc(String address, String name, String version) {
        return new SchemaDocument(null, Instant.EPOCH, database(address, name, version),
                NodeLabels.empty(), RelationshipTypes.empty(), Constraints.empty(), List.of(), List.of());
    }

    private static DatabaseMetadata database(String address, String name, String version) {
        return new DatabaseMetadata(address, name, version);
    }

    private static SchemaDocument docWithLabels(NodeLabel... labels) {
        return new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.of(List.of(labels)), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of());
    }

    private static SchemaDocument docWithRels(RelationshipType... types) {
        return new SchemaDocument(null, Instant.EPOCH, database("", "", ""),
                NodeLabels.empty(), RelationshipTypes.of(List.of(types)), Constraints.empty(),
                List.of(), List.of());
    }

    private static NodeLabel label(String name, long count) {
        return new NodeLabel(name, new LabelStatistics(count, List.of()), Properties.empty(),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
    }

    private static NodeLabel labelWithProperties(String name, long count, Property... properties) {
        return new NodeLabel(name, new LabelStatistics(count, List.of()),
                Properties.of(List.of(properties)),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
    }

    private static Property property(String name, String type, boolean nullable,
                                     DistinctCount distinct, String description, String source) {
        return property(name, List.of(type), nullable, distinct, description, source);
    }

    private static Property property(String name, List<String> types, boolean nullable,
                                     DistinctCount distinct, String description, String source) {
        return new Property(name, new PropertyStatistics(types, nullable, distinct),
                new Annotations(description, source));
    }

    private static RelationshipType rel(String name, long count, Properties properties) {
        return new RelationshipType(name, new RelationshipStatistics(count, List.of()),
                properties, null, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);
    }

    private static RelationshipType relWithProperties(String name, long count, Property... properties) {
        return rel(name, count, Properties.of(List.of(properties)));
    }

    private static RelationshipType parameterisedRel(String name, String parameterName,
                                                      String... instances) {
        var pattern = new RelationshipPattern(
                List.of(new TypeParameter(0, List.of(instances),
                        new ParameterAnnotations(parameterName, ""))),
                List.of(instances));
        return new RelationshipType(name, new RelationshipStatistics(instances.length, List.of(
                new Connection(List.of("Person"), List.of("Company"), instances.length))),
                Properties.empty(), pattern, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);
    }

    private static RelationshipType defaultParameterisedRel(String name, String description,
                                                             String... instances) {
        var pattern = new RelationshipPattern(
                List.of(new TypeParameter(0, List.of(instances),
                        new ParameterAnnotations("v1", description))),
                List.of(instances));
        return new RelationshipType(name, new RelationshipStatistics(instances.length, List.of(
                new Connection(List.of("Person"), List.of("Company"), instances.length))),
                Properties.empty(), pattern, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);
    }

    private static ConstraintDefinition constraint(String name, String label, String... properties) {
        return new ConstraintDefinition(name, "UNIQUENESS",
                new EntityTarget(EntityKind.NODE, List.of(label)),
                List.of(properties), new ConstraintStatistics(null));
    }

    private static ConstraintDefinition compositeConstraint(String name, String label,
                                                            long tupleDistinctCount,
                                                            String... properties) {
        return new ConstraintDefinition(name, "UNIQUENESS",
                new EntityTarget(EntityKind.NODE, List.of(label)),
                List.of(properties), new ConstraintStatistics(tupleDistinctCount));
    }
}
