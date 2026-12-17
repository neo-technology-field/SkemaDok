package com.neo4j.skemadok.generator;

import com.neo4j.skemadok.model.Annotations;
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
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.SchemaIndex;
import com.neo4j.skemadok.model.TypeParameter;
import com.neo4j.skemadok.model.ViewDefinition;
import com.neo4j.skemadok.testing.CurrentModelFixtures;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Hand-crafted current documents for generator tests. No database or Spring context is
 * required.
 */
class SchemaDocumentFixture {

    private static final Instant CAPTURED = Instant.parse("2026-01-15T10:00:00Z");

    static SchemaDocument standard() {
        var id = property("id", List.of("Long"), false, "Primary key", "Core ERP");
        var name = property("name", List.of("String"), true, "Display name", "");
        var person = label("Person", 42_000, LabelRole.ENTITY, null, List.of(),
                "Represents an individual.", "Salesforce", List.of("Active"), List.of(id, name));
        var active = label("Active", 30_000, LabelRole.TAG, null, List.of("Person"),
                "Tag applied to currently active entities.", "", List.of("Person"), List.of());

        var since = property("since", List.of("Date"), true, "Start date of the employment.", "HR System");
        var worksIn = new RelationshipType("WORKS_IN",
                new RelationshipStatistics(5_000, List.of(
                        new Connection(List.of("Person"), List.of("Department"), 5_000))),
                Properties.of(List.of(since)), null,
                new Annotations("Links a person to the department they work in.", "HR System"),
                new RelationshipDisplay(List.of()), false);

        var view = new ViewDefinition("HR Domain", "Human resources entities.",
                List.of("Person", "Active"), List.of("WORKS_IN"), null);

        return document("testdb", person, active, worksIn,
                List.of(new SchemaIndex("person_id_idx", "RANGE",
                        new EntityTarget(EntityKind.NODE, List.of("Person")), List.of("id"),
                        "ONLINE", 0L, "")),
                List.of(constraint("person_id_unique", "Person", "id")),
                List.of(view));
    }

    /**
     * The maintained normative legacy fixture, read through the file boundary. All four
     * generator D01 tests render this same document.
     */
    static SchemaDocument migrated() {
        return CurrentModelFixtures.migratedDocument();
    }

    static SchemaDocument multiConnection() {
        var reportsTo = new RelationshipType("REPORTS_TO",
                new RelationshipStatistics(4_500, List.of(
                        new Connection(List.of("Contractor"), List.of("Manager"), 1_500),
                        new Connection(List.of("Person"), List.of("Manager"), 3_000))),
                Properties.empty(), null, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);

        return new SchemaDocument(CAPTURED, null, new DatabaseMetadata("bolt://localhost:7687", "testdb", "5.26.0"),
                NodeLabels.empty(), RelationshipTypes.of(List.of(reportsTo)), Constraints.empty(),
                List.of(), List.of());
    }

    static SchemaDocument empty() {
        return new SchemaDocument(CAPTURED, null,
                new DatabaseMetadata("bolt://localhost:7687", "emptydb", "5.26.0"),
                NodeLabels.empty(), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of());
    }

    private static SchemaDocument document(String database, NodeLabel person, NodeLabel secondLabel,
                                           NodeLabel thirdLabel, RelationshipType type,
                                           List<SchemaIndex> indexes,
                                           List<ConstraintDefinition> constraints,
                                           List<ViewDefinition> views) {
        return new SchemaDocument(CAPTURED, null,
                new DatabaseMetadata("bolt://localhost:7687", database, "5.26.0"),
                NodeLabels.of(List.of(person, secondLabel, thirdLabel)),
                RelationshipTypes.of(List.of(type)), Constraints.of(constraints), indexes, views);
    }

    private static SchemaDocument document(String database, NodeLabel person, NodeLabel secondLabel,
                                           RelationshipType type,
                                           List<SchemaIndex> indexes,
                                           List<ConstraintDefinition> constraints,
                                           List<ViewDefinition> views) {
        return new SchemaDocument(CAPTURED, null,
                new DatabaseMetadata("bolt://localhost:7687", database, "5.26.0"),
                NodeLabels.of(List.of(person, secondLabel)), RelationshipTypes.of(List.of(type)),
                Constraints.of(constraints), indexes, views);
    }

    private static NodeLabel label(String name, long count, LabelRole role, String parent,
                                   List<String> hosts, String description, String dataSource,
                                   List<String> coLabels, List<Property> properties) {
        return new NodeLabel(name, new LabelStatistics(count, coLabels),
                Properties.of(properties), new LabelClassification(role, parent, hosts),
                new Annotations(description, dataSource), new LabelDisplay(null, List.of()), false);
    }

    private static Property property(String name, List<String> types, boolean nullable,
                                     String description, String dataSource) {
        return new Property(name,
                new PropertyStatistics(types, nullable, DistinctCount.unknown()),
                new Annotations(description, dataSource));
    }

    private static ConstraintDefinition constraint(String name, String label, String... properties) {
        return new ConstraintDefinition(name, "UNIQUENESS",
                new EntityTarget(EntityKind.NODE, List.of(label)), List.of(properties),
                new ConstraintStatistics(null));
    }
}
