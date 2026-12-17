package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.Annotations;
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
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.RelationshipDisplay;
import com.neo4j.skemadok.model.RelationshipStatistics;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the post-collect drift check. No Neo4j connection is needed. The report is a pure
 * function on a hand-built document.
 */
class UnrecognisedElementsReportTest {

    private static SchemaDocument doc(String version, List<NodeLabel> labels,
            List<RelationshipType> relationships, List<ConstraintDefinition> constraints) {
        return new SchemaDocument(
                Instant.now(),
                null,
                new DatabaseMetadata("bolt://localhost:7687", "neo4j", version),
                NodeLabels.of(labels),
                RelationshipTypes.of(relationships),
                Constraints.of(constraints),
                List.of(),
                List.of());
    }

    private static SchemaDocument doc(String version) {
        return doc(version, List.of(), List.of(), List.of());
    }

    private static NodeLabel label(String name, Property... properties) {
        return new NodeLabel(
                name,
                new LabelStatistics(1, List.of()),
                Properties.of(List.of(properties)),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""),
                new LabelDisplay(null, List.of()),
                false);
    }

    private static RelationshipType relationship(String name, Property... properties) {
        return new RelationshipType(
                name,
                new RelationshipStatistics(0, List.of()),
                Properties.of(List.of(properties)),
                null,
                new Annotations("", ""),
                new RelationshipDisplay(List.of()),
                false);
    }

    private static Property prop(String name, String... types) {
        return new Property(name,
                new PropertyStatistics(List.of(types), false, DistinctCount.unknown()),
                new Annotations("", ""));
    }

    private static ConstraintDefinition constraint(String name, String type, String entity,
            List<String> properties) {
        return new ConstraintDefinition(name, type,
                new EntityTarget(EntityKind.NODE, List.of(entity)), properties,
                new ConstraintStatistics(null));
    }

    // detection

    @Test
    void emptyForAFullyRecognisedDocument() {
        var doc = doc("5.26.0",
                List.of(label("Person", prop("name", "String"), prop("tags", "StringArray"))),
                List.of(relationship("KNOWS", prop("since", "Long"))),
                List.of(constraint("c1", "UNIQUENESS", "Person", List.of("name"))));

        assertTrue(UnrecognisedElementsReport.from(doc).isEmpty());
    }

    @Test
    void namesUnrecognisedConstraintWithItsOwner() {
        var doc = doc("2026.05.0", List.of(), List.of(),
                List.of(constraint("weird", "PROPERTY IS SET", "Person", List.of("flag"))));

        var report = UnrecognisedElementsReport.from(doc);
        assertEquals(1, report.items().size());
        var item = report.items().getFirst();
        assertTrue(item.contains("constraint 'weird'"), item);
        assertTrue(item.contains("Person"), item);
        assertTrue(item.contains("PROPERTY IS SET"), item);
    }

    @Test
    void namesUnrecognisedPropertyTypeOnALabel() {
        var doc = doc("5.26.0", List.of(label("Metric", prop("size", "SIZE"))),
                List.of(), List.of());

        var report = UnrecognisedElementsReport.from(doc);
        assertEquals(1, report.items().size());
        var item = report.items().getFirst();
        assertTrue(item.contains("label 'Metric'"), item);
        assertTrue(item.contains("'size'"), item);
        assertTrue(item.contains("SIZE"), item);
    }

    @Test
    void namesUnrecognisedPropertyTypeOnARelationshipType() {
        var doc = doc("5.26.0", List.of(),
                List.of(relationship("KNOWS", prop("weight", "DENSITY"))), List.of());

        var report = UnrecognisedElementsReport.from(doc);
        assertEquals(1, report.items().size());
        assertTrue(report.items().getFirst().contains("relationship type 'KNOWS'"));
    }

    @Test
    void onlyTheUnknownTypesOfAMixedPropertyAreReported() {
        // Schema drift: the same property observed with a known and an unknown type.
        var doc = doc("5.26.0", List.of(label("Metric", prop("mix", "String", "SIZE"))),
                List.of(), List.of());

        var report = UnrecognisedElementsReport.from(doc);
        assertEquals(1, report.items().size());
        assertTrue(report.items().getFirst().contains("[SIZE]"));
    }

    @Test
    void v10UnknownTypesFromAMigratedDocumentAreReportedWithoutBeingDropped() {
        var doc = doc("5.26.0", List.of(label("Metric", prop("size", "FUTURE_TYPE"))),
                List.of(), List.of(constraint("future", "FUTURE_CONSTRAINT", "Metric",
                        List.of("size"))));

        var report = UnrecognisedElementsReport.from(doc);

        assertEquals(2, report.items().size());
        assertTrue(report.items().stream().anyMatch(item -> item.contains("FUTURE_TYPE")));
        assertTrue(report.items().stream().anyMatch(item -> item.contains("FUTURE_CONSTRAINT")));
    }

    // summary

    @Test
    void summaryNamesCountItemsServerVersionAndRemedy() {
        var doc = doc("2026.05.0", List.of(), List.of(),
                List.of(constraint("weird", "PROPERTY IS SET", "Person", List.of("flag"))));

        var summary = UnrecognisedElementsReport.from(doc).summary();
        assertTrue(summary.contains("1 schema element(s)"), summary);
        assertTrue(summary.contains("constraint 'weird'"), summary);
        assertTrue(summary.contains("Server reports 2026.05.0"), summary);
        assertTrue(summary.contains("not replayed by 'seed'"), summary);
        assertTrue(summary.contains("Upgrade SkemaDok"), summary);
    }

    @Test
    void summaryOmitsTheServerLineWhenVersionUnreadable() {
        var doc = doc("unknown", List.of(label("Metric", prop("size", "SIZE"))),
                List.of(), List.of());

        var summary = UnrecognisedElementsReport.from(doc).summary();
        assertFalse(summary.contains("Server reports"), summary);
        assertTrue(summary.contains("SIZE"), summary);
    }
}
