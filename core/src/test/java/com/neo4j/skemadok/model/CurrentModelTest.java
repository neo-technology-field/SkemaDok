package com.neo4j.skemadok.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the construction rules, identity rules and immutability of the current model
 * foundations, plus the acceptance cases M01, M05, M06 and M07.
 */
class CurrentModelTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    // M01: duplicate identity is rejected 

    @Test
    void duplicateNodeLabelNamesAreRejected() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> NodeLabels.of(List.of(label("Person"), label("Person"))));

        assertTrue(failure.getMessage().contains("Person"));
    }

    @Test
    void duplicatePropertyNamesAreRejected() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> Properties.of(List.of(property("source"), property("source"))));

        assertTrue(failure.getMessage().contains("source"));
    }

    @Test
    void duplicateConstraintNamesAreRejected() {
        var first = constraint("person_key", "NODE_KEY", EntityKind.NODE, List.of("Person"), List.of("id"), null);
        var second = constraint("person_key", "NODE_KEY", EntityKind.NODE, List.of("Person"), List.of("id"), null);

        var failure = assertThrows(IllegalArgumentException.class,
                () -> Constraints.of(List.of(first, second)));

        assertTrue(failure.getMessage().contains("person_key"));
    }

    @Test
    void duplicateCoLabelsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new LabelStatistics(1, List.of("Person", "Person")));
    }

    @Test
    void duplicateTagHostsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new LabelClassification(LabelRole.TAG, null, List.of("Person", "Person")));
    }

    @Test
    void duplicateDisplayPropertiesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new LabelDisplay(null, List.of("source", "source")));
    }

    @Test
    void duplicateTargetNamesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new EntityTarget(EntityKind.NODE, List.of("Person", "Person")));
    }

    @Test
    void duplicateConstraintMembersAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> constraint("person_key", "NODE_KEY", EntityKind.NODE, List.of("Person"),
                        List.of("source", "source"), null));
    }

    @Test
    void duplicateIndexPropertiesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> index(List.of("source", "source")));
    }

    // collection identity, ordering and equality 

    @Test
    void collectionValuesAreSortedByExactName() {
        var labels = NodeLabels.of(List.of(label("Zulu"), label("Alpha"), label("Mike")));

        assertEquals(List.of("Alpha", "Mike", "Zulu"),
                labels.values().stream().map(NodeLabel::name).toList());
    }

    @Test
    void collectionsWithTheSameValuesCompareEqualRegardlessOfInputOrder() {
        var first = NodeLabels.of(List.of(label("Zulu"), label("Alpha")));
        var second = NodeLabels.of(List.of(label("Alpha"), label("Zulu")));

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void collectionsAreImmutable() {
        var labels = NodeLabels.of(List.of(label("Person")));
        var properties = Properties.of(List.of(property("source")));
        var constraints = Constraints.of(List.of(constraint("person_key", "NODE_KEY",
                EntityKind.NODE, List.of("Person"), List.of("id"), null)));

        assertThrows(UnsupportedOperationException.class, () -> labels.values().clear());
        assertThrows(UnsupportedOperationException.class, () -> properties.values().clear());
        assertThrows(UnsupportedOperationException.class, () -> constraints.values().clear());
    }

    @Test
    void collectionsIterateTheSameImmutableValues() {
        var labels = NodeLabels.of(List.of(label("Person"), label("Employee")));

        var iterated = new ArrayList<NodeLabel>();
        labels.forEach(iterated::add);

        assertEquals(labels.values(), iterated);
        assertEquals(2, labels.size());
        assertFalse(labels.isEmpty());
        assertTrue(NodeLabels.empty().isEmpty());
        assertEquals(0, NodeLabels.empty().size());
    }

    @Test
    void unknownLookupsUseTheElementNoun() {
        var labels = NodeLabels.empty();
        var properties = Properties.empty();
        var constraints = Constraints.empty();

        assertEquals("Unknown label: Missing",
                assertThrows(IllegalArgumentException.class, () -> labels.get("Missing")).getMessage());
        assertEquals("Unknown property: Missing",
                assertThrows(IllegalArgumentException.class, () -> properties.get("Missing")).getMessage());
        assertEquals("Unknown constraint: Missing",
                assertThrows(IllegalArgumentException.class, () -> constraints.get("Missing")).getMessage());
        assertTrue(labels.find("Missing").isEmpty());
        assertTrue(properties.find("Missing").isEmpty());
        assertTrue(constraints.find("Missing").isEmpty());
    }

    @Test
    void mutatingSuppliedListsDoesNotChangeConstructedCollections() {
        var supplied = new ArrayList<>(List.of(label("Zulu"), label("Alpha")));
        var labels = NodeLabels.of(supplied);

        supplied.clear();

        assertEquals(List.of("Alpha", "Zulu"),
                labels.values().stream().map(NodeLabel::name).toList());
    }

    // M05: distinct-count states 

    @Test
    void unknownDistinctCountRejectsACount() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> new DistinctCount(DistinctCount.Kind.UNKNOWN, 0L));

        assertEquals("UNKNOWN must not carry a count", failure.getMessage());
    }

    @Test
    void knownDistinctCountsRequireACount() {
        assertEquals("Known counts must be non-negative",
                assertThrows(IllegalArgumentException.class,
                        () -> new DistinctCount(DistinctCount.Kind.EXACT, null)).getMessage());
        assertEquals("Known counts must be non-negative",
                assertThrows(IllegalArgumentException.class,
                        () -> new DistinctCount(DistinctCount.Kind.LOWER_BOUND, null)).getMessage());
    }

    @Test
    void negativeKnownDistinctCountIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> DistinctCount.exact(-1));
        assertThrows(IllegalArgumentException.class, () -> DistinctCount.lowerBound(-1));
    }

    @Test
    void exactZeroIsValidObservedEvidence() {
        var zero = DistinctCount.exact(0);

        assertEquals(DistinctCount.Kind.EXACT, zero.kind());
        assertEquals(0L, zero.count());
        assertFalse(zero.exactPositive());
    }

    @Test
    void knownPositiveDistinctCountIsPositiveEvidence() {
        assertTrue(DistinctCount.exact(1).exactPositive());
        assertFalse(DistinctCount.lowerBound(1000).exactPositive());
        assertFalse(DistinctCount.unknown().exactPositive());
    }

    @Test
    void distinctCountKindIsMandatory() {
        assertThrows(NullPointerException.class, () -> new DistinctCount(null, null));
    }

    // M06: defensive copies and encoded JSON 

    @Test
    void mutatingSuppliedListsDoesNotChangeEncodedJson() throws Exception {
        var supplied = new ArrayList<>(List.of(property("source")));
        var properties = Properties.of(supplied);
        var before = JSON.writeValueAsString(properties.values());

        supplied.clear();

        assertEquals(before, JSON.writeValueAsString(properties.values()));
        assertEquals(List.of("source"), properties.values().stream().map(Property::name).toList());
    }

    // M07: entity-kind separation in constraint lookups 

    @Test
    void nodeConstraintLookupsDoNotSeeRelationshipConstraints() {
        var nodeConstraint = constraint("person_node", "NODE_PROPERTY_UNIQUENESS",
                EntityKind.NODE, List.of("Person"), List.of("id"), null);
        var relationshipConstraint = constraint("person_relationship", "RELATIONSHIP_UNIQUENESS",
                EntityKind.RELATIONSHIP, List.of("Person"), List.of("id"), null);
        var constraints = Constraints.of(List.of(nodeConstraint, relationshipConstraint));

        assertEquals(List.of(nodeConstraint), constraints.forNode("Person"));
        assertEquals(List.of(relationshipConstraint), constraints.forRelationship("Person"));
        assertEquals(List.of(nodeConstraint), constraints.uniqueForNode("Person"));
        assertEquals(List.of(relationshipConstraint), constraints.uniqueForRelationship("Person"));
    }

    @Test
    void nonUniqueConstraintsAreExcludedFromUniqueLookups() {
        var existence = constraint("person_exists", "NODE_PROPERTY_EXISTENCE",
                EntityKind.NODE, List.of("Person"), List.of("id"), null);
        var constraints = Constraints.of(List.of(existence));

        assertEquals(List.of(existence), constraints.forNode("Person"));
        assertTrue(constraints.uniqueForNode("Person").isEmpty());
    }

    @Test
    void constraintLookupsReturnTheStoredDefinitions() {
        var definition = constraint("person_key", "NODE_KEY", EntityKind.NODE,
                List.of("Person"), List.of("source", "external"), 12L);
        var constraints = Constraints.of(List.of(definition));

        assertSame(definition, constraints.get("person_key"));
        assertSame(definition, constraints.forNode("Person").getFirst());
        assertSame(definition, constraints.uniqueForNode("Person").getFirst());
    }

    @Test
    void constraintLookupsRequireEveryTargetNameToMatch() {
        var multiLabel = constraint("multi", "NODE_KEY", EntityKind.NODE,
                List.of("Person", "Employee"), List.of("id"), null);
        var constraints = Constraints.of(List.of(multiLabel));

        assertEquals(List.of(multiLabel), constraints.forNode("Person"));
        assertEquals(List.of(multiLabel), constraints.forNode("Employee"));
        assertTrue(constraints.forNode("Company").isEmpty());
    }

    // constraint interpretation 

    @Test
    void knownConstraintKindsExposeTheirSemantics() {
        var uniqueness = constraint("uq", "UNIQUENESS", EntityKind.NODE, List.of("Person"), List.of("id"), null);
        var nodeKey = constraint("key", "NODE_KEY", EntityKind.NODE, List.of("Person"), List.of("id"), null);
        var relationshipKey = constraint("rel_key", "REL_KEY", EntityKind.RELATIONSHIP,
                List.of("KNOWS"), List.of("id"), null);
        var existence = constraint("exists", "NODE_PROPERTY_EXISTENCE",
                EntityKind.NODE, List.of("Person"), List.of("id"), null);

        assertEquals(ConstraintType.NODE_PROPERTY_UNIQUENESS, uniqueness.kind().orElseThrow());
        assertTrue(uniqueness.uniqueness());
        assertFalse(uniqueness.guaranteesExistence());
        assertFalse(uniqueness.composite());

        assertTrue(nodeKey.guaranteesExistence());
        assertTrue(nodeKey.uniqueness());
        assertTrue(relationshipKey.guaranteesExistence());
        assertTrue(relationshipKey.uniqueness());

        assertFalse(existence.uniqueness());
        assertFalse(existence.guaranteesExistence());
    }

    @Test
    void recognisedConstraintAliasesAreStoredCanonically() {
        var uniqueness = constraint("uq", "UNIQUENESS", EntityKind.NODE,
                List.of("Person"), List.of("id"), null);
        var relationshipKey = constraint("rel_key", "REL_KEY", EntityKind.RELATIONSHIP,
                List.of("KNOWS"), List.of("id"), null);

        assertEquals("NODE_PROPERTY_UNIQUENESS", uniqueness.type());
        assertEquals("RELATIONSHIP_KEY", relationshipKey.type());
    }

    @Test
    void aliasedAndCanonicalDefinitionsCompareEqual() {
        var aliased = constraint("uq", "UNIQUENESS", EntityKind.NODE,
                List.of("Person"), List.of("source", "external"), 6L);
        var canonical = constraint("uq", "NODE_PROPERTY_UNIQUENESS", EntityKind.NODE,
                List.of("Person"), List.of("source", "external"), 6L);

        assertEquals(canonical, aliased);
        assertEquals(canonical.hashCode(), aliased.hashCode());
        assertEquals(Constraints.of(List.of(canonical)), Constraints.of(List.of(aliased)));
    }

    @Test
    void unknownConstraintTypesAreRetainedExactly() {
        var unknown = constraint("future", " Future_Constraint ", EntityKind.NODE,
                List.of("Person"), List.of("id"), null);

        assertEquals(" Future_Constraint ", unknown.type());
        assertTrue(unknown.kind().isEmpty());
    }

    @Test
    void unknownConstraintTypesNeverInventAKind() {
        var unknown = constraint("future", "FUTURE_CONSTRAINT",
                EntityKind.NODE, List.of("Person"), List.of("id"), 5L);

        assertTrue(unknown.kind().isEmpty());
        assertFalse(unknown.uniqueness());
        assertFalse(unknown.guaranteesExistence());
        assertFalse(unknown.composite());
    }

    @Test
    void compositeMeansUniquenessOnMoreThanOneMember() {
        var composite = constraint("composite", "NODE_PROPERTY_UNIQUENESS",
                EntityKind.NODE, List.of("Person"), List.of("source", "external"), 6L);

        assertTrue(composite.composite());
        assertTrue(composite.uniqueness());
    }

    @Test
    void knownNonCompositeConstraintsCannotCarryTupleStatistics() {
        assertThrows(IllegalArgumentException.class,
                () -> constraint("single", "NODE_PROPERTY_UNIQUENESS",
                        EntityKind.NODE, List.of("Person"), List.of("id"), 1L));
        assertThrows(IllegalArgumentException.class,
                () -> constraint("key", "NODE_KEY",
                        EntityKind.NODE, List.of("Person"), List.of("id"), 1L));
        assertThrows(IllegalArgumentException.class,
                () -> constraint("existence", "NODE_PROPERTY_EXISTENCE",
                        EntityKind.NODE, List.of("Person"), List.of("id"), 1L));
    }

    @Test
    void unknownConstraintsMayCarryTupleStatistics() {
        var unknown = constraint("future", "FUTURE_CONSTRAINT",
                EntityKind.NODE, List.of("Person"), List.of("source", "external"), 6L);

        assertEquals(6L, unknown.statistics().tupleDistinctCount());
    }

    // construction rules 

    @Test
    void identityNamesMustBePresent() {
        assertThrows(IllegalArgumentException.class, () -> label(""));
        assertThrows(IllegalArgumentException.class, () -> label("  "));
        assertThrows(NullPointerException.class, () -> label(null));
        assertThrows(IllegalArgumentException.class, () -> property(""));
        assertThrows(IllegalArgumentException.class, () -> new EntityTarget(EntityKind.NODE, List.of("")));
        assertThrows(IllegalArgumentException.class, () -> new LabelOverlap("", 1));
        assertThrows(IllegalArgumentException.class, () -> new LabelCount("", 1));
    }

    @Test
    void identityNamesArePreservedExactly() {
        var label = label(" Person ");

        assertEquals(" Person ", label.name());
    }

    @Test
    void countsMustBeNonNegative() {
        assertThrows(IllegalArgumentException.class, () -> new LabelStatistics(-1, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new ConstraintStatistics(-1L));
        assertThrows(IllegalArgumentException.class, () -> index(List.of("source"), -1));
        assertThrows(IllegalArgumentException.class, () -> new LabelOverlap("Person", -1));
    }

    @Test
    void classificationRequiresARoleAndAUsableParent() {
        assertThrows(NullPointerException.class,
                () -> new LabelClassification(null, null, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new LabelClassification(LabelRole.HIERARCHY, " ", List.of()));
        assertNull(new LabelClassification(LabelRole.ENTITY, null, List.of()).parent());
    }

    @Test
    void annotationTextIsNeverNullButMayBeEmpty() {
        assertEquals(new Annotations("", ""), new Annotations("", ""));
        assertThrows(NullPointerException.class, () -> new Annotations(null, ""));
        assertThrows(NullPointerException.class, () -> new Annotations("", null));
    }

    @Test
    void databaseMetadataTextIsNeverNull() {
        assertThrows(NullPointerException.class, () -> new DatabaseMetadata(null, "sample", "5.26.0"));
        assertEquals(new DatabaseMetadata("", "", ""), new DatabaseMetadata("", "", ""));
    }

    @Test
    void labelColourIsNotValidated() {
        assertNull(new LabelDisplay(null, List.of()).colour());
        assertEquals("#not-a-palette", new LabelDisplay("#not-a-palette", List.of()).colour());
    }

    @Test
    void collectionsRejectNullInputsAndNullElements() {
        assertThrows(NullPointerException.class, () -> NodeLabels.of(null));
        assertThrows(NullPointerException.class, () -> Properties.of(null));
        assertThrows(NullPointerException.class, () -> Constraints.of(null));
        assertThrows(NullPointerException.class, () -> new LabelStatistics(0, null));
        assertThrows(NullPointerException.class, () -> new LabelClassification(LabelRole.ENTITY, null, null));
        assertThrows(NullPointerException.class, () -> new LabelDisplay(null, null));
        assertThrows(NullPointerException.class, () -> new EntityTarget(EntityKind.NODE, null));
        assertThrows(NullPointerException.class, () -> new PropertyStatistics(null, true, DistinctCount.unknown()));
        assertThrows(NullPointerException.class, () -> new PropertyStatistics(List.of("String"), true, null));
        assertThrows(NullPointerException.class,
                () -> NodeLabels.of(java.util.Arrays.asList(label("Person"), null)));
    }

    @Test
    void coLabelsSortWhileOrderedNamesKeepTheirOrder() {
        var statistics = new LabelStatistics(3, List.of("Zulu", "Alpha"));
        var classification = new LabelClassification(LabelRole.TAG, null, List.of("Zulu", "Alpha"));
        var display = new LabelDisplay(null, List.of("Zulu", "Alpha"));
        var target = new EntityTarget(EntityKind.NODE, List.of("Zulu", "Alpha"));
        var constraint = constraint("key", "NODE_KEY", EntityKind.NODE,
                List.of("Zulu", "Alpha"), List.of("source", "external"), null);

        assertEquals(List.of("Alpha", "Zulu"), statistics.coLabels());
        assertEquals(List.of("Zulu", "Alpha"), classification.taggedEntities());
        assertEquals(List.of("Zulu", "Alpha"), display.properties());
        assertEquals(List.of("Zulu", "Alpha"), target.names());
        assertEquals(List.of("source", "external"), constraint.properties());
    }

    @Test
    void propertyTypesArePreservedImmutableAndUnknownTolerant() {
        var supplied = new ArrayList<>(List.of("String", "FUTURE_TYPE"));
        var statistics = new PropertyStatistics(supplied, true, DistinctCount.unknown());

        supplied.clear();

        assertEquals(List.of("String", "FUTURE_TYPE"), statistics.types());
    }

    @Test
    void indexConfigIsPreservedAsText() {
        var index = new SchemaIndex("person_source", "RANGE",
                new EntityTarget(EntityKind.NODE, List.of("Person")), List.of("source"),
                "ONLINE", 7, "{\"spatial.cartesian.min\":[-100.0,-100.0]}");

        assertEquals("{\"spatial.cartesian.min\":[-100.0,-100.0]}", index.indexConfig());
        assertEquals(7, index.readCount());
    }

    // record copy operations 

    @Test
    void nodeLabelCopyOperationsKeepOtherFieldsUnchanged() {
        var original = label("Person");
        var classification = new LabelClassification(LabelRole.TAG, "Base", List.of("Person"));
        var annotations = new Annotations("Person record", "CRM");
        var display = new LabelDisplay("#2d6a4f", List.of("source"));
        var properties = Properties.of(List.of(property("source")));

        var classified = original.withClassification(classification);
        assertEquals(classification, classified.classification());
        assertUnchangedApartFromClassification(original, classified);

        assertEquals(annotations, original.withAnnotations(annotations).annotations());
        assertEquals(display, original.withDisplay(display).display());
        assertEquals(properties, original.withProperties(properties).properties());
        assertTrue(original.withRemoved(true).removed());
        assertFalse(original.removed());
    }

    @Test
    void propertyCopyOperationsKeepOtherFieldsUnchanged() {
        var original = property("source");
        var annotations = new Annotations("Source system", "CRM");
        var statistics = new PropertyStatistics(List.of("Long"), false, DistinctCount.exact(2));

        var annotated = original.withAnnotations(annotations);
        var restated = original.withStatistics(statistics);

        assertEquals(original.name(), annotated.name());
        assertEquals(original.statistics(), annotated.statistics());
        assertEquals(annotations, annotated.annotations());

        assertEquals(original.name(), restated.name());
        assertEquals(original.annotations(), restated.annotations());
        assertEquals(statistics, restated.statistics());
    }

    // relationship model 

    @Test
    void relationshipTypeNamesAreUnique() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> RelationshipTypes.of(List.of(relationship("KNOWS"), relationship("KNOWS"))));

        assertTrue(failure.getMessage().contains("KNOWS"));
    }

    @Test
    void relationshipTypesAreSortedAndIterateImmutably() {
        var types = RelationshipTypes.of(List.of(relationship("WORKS_FOR"), relationship("KNOWS")));

        assertEquals(List.of("KNOWS", "WORKS_FOR"),
                types.values().stream().map(RelationshipType::name).toList());
        assertEquals("KNOWS", types.get("KNOWS").name());
        assertTrue(types.find("MISSING").isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> types.values().clear());
    }

    @Test
    void connectionsAreDefensivelyCopiedAndSortedByEndpointNames() {
        var starts = new ArrayList<>(List.of("Zulu", "Alpha"));
        var connection = new Connection(starts, List.of("Person"), 2);

        starts.clear();

        assertEquals(List.of("Alpha", "Zulu"), connection.startLabels());
    }

    @Test
    void connectionsSortByDescendingCountThenEndpointLists() {
        var cheap = new Connection(List.of("Person"), List.of("Company"), 1);
        var frequentZulu = new Connection(List.of("Zulu"), List.of("Company"), 5);
        var frequentAlpha = new Connection(List.of("Alpha"), List.of("Company"), 5);
        var statistics = new RelationshipStatistics(11, List.of(cheap, frequentZulu, frequentAlpha));

        assertEquals(List.of(frequentAlpha, frequentZulu, cheap), statistics.connections());
    }

    @Test
    void relationshipStatisticsRequireNonNegativeCounts() {
        assertThrows(IllegalArgumentException.class, () -> new RelationshipStatistics(-1, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new Connection(List.of("Person"), List.of("Company"), -1));
    }

    @Test
    void plainRelationshipTypeExposesItsNameAsDisplayName() {
        var plain = relationship("KNOWS");

        assertFalse(plain.parameterised());
        assertEquals("KNOWS", plain.displayName());
        assertNull(plain.pattern());
    }

    @Test
    void parameterisedRelationshipTypeRemovesOneTrailingUnderscoreAndNamesItsSlots() {
        var parameter = new TypeParameter(0, List.of("Q1", "Q2"),
                new ParameterAnnotations("quarter", "Reporting quarter"));
        var type = new RelationshipType(
                "KNOWS_",
                new RelationshipStatistics(2, List.of()),
                Properties.empty(),
                new RelationshipPattern(List.of(parameter), List.of("KNOWS_Q1", "KNOWS_Q2")),
                new Annotations("", ""),
                new RelationshipDisplay(List.of()),
                false);

        assertTrue(type.parameterised());
        assertEquals("KNOWS_{quarter}", type.displayName());
    }

    @Test
    void patternParametersAreSortedByPositionAndPositionsMustBeUnique() {
        var second = new TypeParameter(1, List.of("2025"), new ParameterAnnotations("year", ""));
        var first = new TypeParameter(0, List.of("Q1"), new ParameterAnnotations("quarter", ""));
        var pattern = new RelationshipPattern(List.of(second, first), List.of("REL_2025_Q1"));

        assertEquals(List.of(first, second), pattern.parameters());
        assertThrows(IllegalArgumentException.class,
                () -> new RelationshipPattern(List.of(first, second, first), List.of("REL")));
    }

    @Test
    void patternRequiresAtLeastOneParameterAndOneInstance() {
        var parameter = new TypeParameter(0, List.of("Q1"), new ParameterAnnotations("quarter", ""));

        assertThrows(IllegalArgumentException.class,
                () -> new RelationshipPattern(List.of(), List.of("REL_Q1")));
        assertThrows(IllegalArgumentException.class,
                () -> new RelationshipPattern(List.of(parameter), List.of()));
    }

    @Test
    void parameterExamplesAndInstancesRejectDuplicates() {
        assertThrows(IllegalArgumentException.class,
                () -> new TypeParameter(0, List.of("Q1", "Q1"),
                        new ParameterAnnotations("quarter", "")));
        var parameter = new TypeParameter(0, List.of("Q1"), new ParameterAnnotations("quarter", ""));

        assertThrows(IllegalArgumentException.class,
                () -> new RelationshipPattern(List.of(parameter), List.of("REL_Q1", "REL_Q1")));
    }

    @Test
    void i3ParameterExamplesAllowEmptyValuesButRejectDuplicates() {
        var parameter = new TypeParameter(0, List.of("", "X"),
                new ParameterAnnotations("slot", ""));

        assertEquals(List.of("", "X"), parameter.exampleValues());
        assertThrows(IllegalArgumentException.class,
                () -> new TypeParameter(0, List.of("", ""),
                        new ParameterAnnotations("slot", "")));
    }

    @Test
    void parameterPositionMustBeNonNegative() {
        assertThrows(IllegalArgumentException.class,
                () -> new TypeParameter(-1, List.of(), new ParameterAnnotations("quarter", "")));
    }

    @Test
    void parameterNameMustBeNonBlank() {
        assertThrows(IllegalArgumentException.class,
                () -> new ParameterAnnotations("", ""));
        assertThrows(NullPointerException.class,
                () -> new ParameterAnnotations(null, ""));
        assertEquals("", new ParameterAnnotations("v1", "").description());
    }

    @Test
    void relationshipCopyOperationsKeepOtherFieldsUnchanged() {
        var original = relationship("KNOWS");

        assertEquals("Reads", original.withAnnotations(new Annotations("Reads", "CRM")).annotations().description());
        assertEquals(List.of("since"),
                original.withDisplay(new RelationshipDisplay(List.of("since"))).display().properties());
        assertEquals(Properties.empty(), original.withProperties(Properties.empty()).properties());
        assertNull(original.withPattern(null).pattern());
        assertTrue(original.withRemoved(true).removed());
        assertEquals("KNOWS", original.name());
        assertEquals(original.statistics(), original.withRemoved(true).statistics());
    }

    // schema document 

    @Test
    void schemaDocumentCopiesViewsAndSupportsEditTimeAndViewReplacement() {
        var labels = new ArrayList<>(List.of("Person"));
        var view = new ViewDefinition("People").withLabels(labels);
        var supplied = new ArrayList<>(List.of(view));
        var document = document(supplied);

        supplied.clear();
        labels.clear();
        labels.add("Employee");

        assertEquals(List.of("Person"), document.views().getFirst().getLabels());
        assertNull(document.lastEditedAt());
        var edited = document.withLastEditedAt(java.time.Instant.EPOCH);
        assertEquals(java.time.Instant.EPOCH, edited.lastEditedAt());
        assertEquals(List.of("People"),
                edited.views().stream().map(ViewDefinition::getName).toList());
        assertEquals(List.of("Person"), edited.views().getFirst().getLabels());

        var replaced = document.withViews(List.of(new ViewDefinition("Teams")));
        assertEquals(List.of("Teams"), replaced.views().stream().map(ViewDefinition::getName).toList());
        assertEquals(List.of("Person"), document.views().getFirst().getLabels());
    }

    @Test
    void viewAndLayoutRecordsCopyInputsAndRejectMutation() {
        var nodes = new LinkedHashMap<>(Map.of("Person", new NodePosition(1, 2)));
        var points = new ArrayList<>(List.of(new NodePosition(3, 4)));
        Map<String, List<NodePosition>> waypoints = new LinkedHashMap<>();
        waypoints.put("KNOWS--Person--Person", points);
        var layout = new CanvasLayout(nodes, waypoints, 0.75, 12.0, -8.0, "boxes", "LR");
        var labels = new ArrayList<>(List.of("Person", "Employee"));
        var relationships = new ArrayList<>(List.of("KNOWS"));
        var view = new ViewDefinition("People", "People overview", labels, relationships, layout);

        nodes.clear();
        points.add(new NodePosition(9, 9));
        waypoints.clear();
        labels.clear();
        relationships.clear();

        assertEquals(Map.of("Person", new NodePosition(1, 2)), view.getLayout().getNodes());
        assertEquals(List.of(new NodePosition(3, 4)),
                view.getLayout().getEdgeWaypoints().get("KNOWS--Person--Person"));
        assertEquals(0.75, view.getLayout().getZoom());
        assertEquals(12.0, view.getLayout().getPanX());
        assertEquals(-8.0, view.getLayout().getPanY());
        assertEquals("boxes", view.getLayout().getHierarchyMode());
        assertEquals("LR", view.getLayout().getRouteDirection());
        assertEquals(List.of("Person", "Employee"), view.getLabels());
        assertEquals(List.of("KNOWS"), view.getRelationshipTypes());

        assertThrows(UnsupportedOperationException.class, () -> view.getLabels().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> view.getRelationshipTypes().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> view.getLayout().getNodes().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> view.getLayout().getEdgeWaypoints().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> view.getLayout().getEdgeWaypoints().get("KNOWS--Person--Person").clear());
    }

    @Test
    void viewDefinitionNormalisesNullDescriptionAndMemberships() {
        var view = new ViewDefinition("People", null, null, null, null);

        assertEquals("", view.getDescription());
        assertTrue(view.getLabels().isEmpty());
        assertTrue(view.getRelationshipTypes().isEmpty());
        assertNull(view.getLayout());
        assertThrows(UnsupportedOperationException.class, () -> view.getLabels().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> view.getRelationshipTypes().clear());
    }

    @Test
    void canvasLayoutNormalisesNullMapsAndKeepsNullWaypointLists() {
        var layout = new CanvasLayout(null, null, 1.0, 0.0, 0.0, null, null);

        assertTrue(layout.getNodes().isEmpty());
        assertTrue(layout.getEdgeWaypoints().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> layout.getNodes().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> layout.getEdgeWaypoints().clear());

        Map<String, List<NodePosition>> waypoints = new LinkedHashMap<>();
        waypoints.put("KNOWS--Person--Person", null);
        var withNullWaypoints = new CanvasLayout().withEdgeWaypoints(waypoints);

        assertTrue(withNullWaypoints.getEdgeWaypoints()
                .containsKey("KNOWS--Person--Person"));
        assertNull(withNullWaypoints.getEdgeWaypoints().get("KNOWS--Person--Person"));
        assertThrows(UnsupportedOperationException.class,
                () -> withNullWaypoints.getEdgeWaypoints().clear());
    }

    @Test
    void canvasLayoutPreservesInsertionOrderInMaps() {
        var nodes = new LinkedHashMap<String, NodePosition>();
        nodes.put("Zeta", new NodePosition(1, 2));
        nodes.put("Alpha", new NodePosition(3, 4));
        Map<String, List<NodePosition>> waypoints = new LinkedHashMap<>();
        waypoints.put("Zeta--Person--Person", List.of(new NodePosition(5, 6)));
        waypoints.put("Alpha--Person--Person", List.of(new NodePosition(7, 8)));
        var layout = new CanvasLayout(nodes, waypoints, 1.0, 0.0, 0.0, null, null);

        assertEquals(List.of("Zeta", "Alpha"),
                new ArrayList<>(layout.getNodes().keySet()));
        assertEquals(List.of("Zeta--Person--Person", "Alpha--Person--Person"),
                new ArrayList<>(layout.getEdgeWaypoints().keySet()));
    }

    @Test
    void viewAndLayoutDefaultConstructorsUseEmptyDefaults() {
        var view = new ViewDefinition("People");

        assertEquals("People", view.getName());
        assertEquals("", view.getDescription());
        assertTrue(view.getLabels().isEmpty());
        assertTrue(view.getRelationshipTypes().isEmpty());
        assertNull(view.getLayout());
        assertThrows(UnsupportedOperationException.class, () -> view.getLabels().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> view.getRelationshipTypes().clear());

        var layout = new CanvasLayout();

        assertTrue(layout.getNodes().isEmpty());
        assertTrue(layout.getEdgeWaypoints().isEmpty());
        assertEquals(1.0, layout.getZoom());
        assertEquals(0.0, layout.getPanX());
        assertEquals(0.0, layout.getPanY());
        assertNull(layout.getHierarchyMode());
        assertNull(layout.getRouteDirection());
        assertThrows(UnsupportedOperationException.class, () -> layout.getNodes().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> layout.getEdgeWaypoints().clear());
    }

    @Test
    void schemaDocumentWithViewsCopiesTheCallerList() {
        var document = document(List.of());
        var first = new ViewDefinition("People");
        var second = new ViewDefinition("Teams");
        var supplied = new ArrayList<>(List.of(first, second));

        var replaced = document.withViews(supplied);
        supplied.clear();

        assertEquals(List.of(first, second), replaced.views());
    }

    @Test
    void viewAndLayoutCopyWithMethodsKeepOtherFieldsUnchanged() {
        var waypoint = new NodePosition(3, 4);
        var originalNodes = Map.of("Person", new NodePosition(1, 2));
        var originalWaypoints = Map.of("KNOWS--Person--Person", List.of(waypoint));
        var layout = new CanvasLayout(
                originalNodes, originalWaypoints, 0.75, 12.0, -8.0, "boxes", "LR");
        var originalLabels = List.of("Person");
        var originalRelationships = List.of("KNOWS");
        var view = new ViewDefinition("People", "People overview",
                originalLabels, originalRelationships, layout);

        var renamed = view.withName("Staff");
        assertViewFields(renamed, "Staff", "People overview", originalLabels,
                originalRelationships, layout);

        var described = view.withDescription("Staff overview");
        assertViewFields(described, "People", "Staff overview", originalLabels,
                originalRelationships, layout);

        var relabelled = view.withLabels(List.of("Employee"));
        assertViewFields(relabelled, "People", "People overview", List.of("Employee"),
                originalRelationships, layout);

        var retyped = view.withRelationshipTypes(List.of("WORKS_FOR"));
        assertViewFields(retyped, "People", "People overview", originalLabels,
                List.of("WORKS_FOR"), layout);

        var replacementLayout = layout.withZoom(2.0);
        var relaid = view.withLayout(replacementLayout);
        assertViewFields(relaid, "People", "People overview", originalLabels,
                originalRelationships, replacementLayout);

        var withoutLayout = view.withLayout(null);
        assertViewFields(withoutLayout, "People", "People overview", originalLabels,
                originalRelationships, null);

        var movedNodes = layout.withNodes(Map.of("Employee", new NodePosition(5, 6)));
        assertLayoutFields(movedNodes, Map.of("Employee", new NodePosition(5, 6)),
                originalWaypoints, 0.75, 12.0, -8.0, "boxes", "LR");

        var replacedWaypoints = Map.of("WORKS_FOR--Person--Company",
                List.of(new NodePosition(7, 8)));
        var rerouted = layout.withEdgeWaypoints(replacedWaypoints);
        assertLayoutFields(rerouted, originalNodes, replacedWaypoints, 0.75, 12.0, -8.0,
                "boxes", "LR");

        var zoomed = layout.withZoom(2.0);
        assertLayoutFields(zoomed, originalNodes, originalWaypoints, 2.0, 12.0, -8.0,
                "boxes", "LR");

        var pannedX = layout.withPanX(20.0);
        assertLayoutFields(pannedX, originalNodes, originalWaypoints, 0.75, 20.0, -8.0,
                "boxes", "LR");

        var pannedY = layout.withPanY(4.0);
        assertLayoutFields(pannedY, originalNodes, originalWaypoints, 0.75, 12.0, 4.0,
                "boxes", "LR");

        var moded = layout.withHierarchyMode("edges");
        assertLayoutFields(moded, originalNodes, originalWaypoints, 0.75, 12.0, -8.0,
                "edges", "LR");

        var directed = layout.withRouteDirection("TB");
        assertLayoutFields(directed, originalNodes, originalWaypoints, 0.75, 12.0, -8.0,
                "boxes", "TB");

        assertViewFields(view, "People", "People overview", originalLabels,
                originalRelationships, layout);
        assertLayoutFields(layout, originalNodes, originalWaypoints, 0.75, 12.0, -8.0,
                "boxes", "LR");
    }

    private static void assertViewFields(ViewDefinition view, String name, String description,
            List<String> labels, List<String> relationshipTypes, CanvasLayout layout) {
        assertEquals(name, view.getName());
        assertEquals(description, view.getDescription());
        assertEquals(labels, view.getLabels());
        assertEquals(relationshipTypes, view.getRelationshipTypes());
        assertEquals(layout, view.getLayout());
    }

    private static void assertLayoutFields(CanvasLayout layout,
            Map<String, NodePosition> nodes, Map<String, List<NodePosition>> edgeWaypoints,
            double zoom, double panX, double panY, String hierarchyMode, String routeDirection) {
        assertEquals(nodes, layout.getNodes());
        assertEquals(edgeWaypoints, layout.getEdgeWaypoints());
        assertEquals(zoom, layout.getZoom());
        assertEquals(panX, layout.getPanX());
        assertEquals(panY, layout.getPanY());
        assertEquals(hierarchyMode, layout.getHierarchyMode());
        assertEquals(routeDirection, layout.getRouteDirection());
    }

    private static RelationshipType relationship(String name) {
        return new RelationshipType(
                name,
                new RelationshipStatistics(0, List.of()),
                Properties.empty(),
                null,
                new Annotations("", ""),
                new RelationshipDisplay(List.of()),
                false);
    }

    private static SchemaDocument document(List<ViewDefinition> views) {
        return new SchemaDocument(
                java.time.Instant.EPOCH,
                null,
                new DatabaseMetadata("bolt://example.invalid:7687", "sample", "5.26.0"),
                NodeLabels.empty(),
                RelationshipTypes.empty(),
                Constraints.empty(),
                List.of(),
                views);
    }

    private static void assertUnchangedApartFromClassification(NodeLabel original, NodeLabel copy) {
        assertEquals(original.name(), copy.name());
        assertEquals(original.statistics(), copy.statistics());
        assertEquals(original.properties(), copy.properties());
        assertEquals(original.annotations(), copy.annotations());
        assertEquals(original.display(), copy.display());
        assertEquals(original.removed(), copy.removed());
    }

    // fixtures 

    private static NodeLabel label(String name) {
        return new NodeLabel(
                name,
                new LabelStatistics(0, List.of()),
                Properties.empty(),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""),
                new LabelDisplay(null, List.of()),
                false);
    }

    private static Property property(String name) {
        return new Property(
                name,
                new PropertyStatistics(List.of("String"), true, DistinctCount.unknown()),
                new Annotations("", ""));
    }

    private static ConstraintDefinition constraint(String name, String type, EntityKind kind,
            List<String> names, List<String> properties, Long tupleDistinctCount) {
        return new ConstraintDefinition(
                name,
                type,
                new EntityTarget(kind, names),
                properties,
                new ConstraintStatistics(tupleDistinctCount));
    }

    private static SchemaIndex index(List<String> properties) {
        return index(properties, 0);
    }

    private static SchemaIndex index(List<String> properties, long readCount) {
        return new SchemaIndex("person_source", "RANGE",
                new EntityTarget(EntityKind.NODE, List.of("Person")), properties,
                "ONLINE", readCount, "{}");
    }
}
