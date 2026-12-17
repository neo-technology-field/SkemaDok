package com.neo4j.skemadok.testing;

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
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.SchemaIndex;
import com.neo4j.skemadok.model.TypeParameter;
import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.ViewDefinition;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.seeder.SchemaSeeder;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Builders for current-model values in app tests.
 *
 * Every value uses a record constructor. There are no setters and no other shapes. A test that
 * compiles against this helper uses the current model directly.
 */
public final class CurrentModelFixtures {

    private CurrentModelFixtures() {
    }

    public static SchemaDocument document(NodeLabel... labels) {
        return new SchemaDocument(null, null, new DatabaseMetadata("", "neo4j", "5.26.0"),
                NodeLabels.of(List.of(labels)), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of());
    }

    public static SchemaDocument documentWith(NodeLabels labels, RelationshipTypes types,
                                              Constraints constraints, List<SchemaIndex> indexes,
                                              List<ViewDefinition> views) {
        return new SchemaDocument(null, null, new DatabaseMetadata("", "neo4j", "5.26.0"),
                labels, types, constraints, indexes, views);
    }

    /**
     * Builds a seed plan with default options.
     */
    public static SeedPlan seedPlan(SchemaDocument document) {
        return new SchemaSeeder().plan(document, SeedOptions.defaults());
    }

    public static NodeLabels labels(NodeLabel... labels) {
        return NodeLabels.of(List.of(labels));
    }

    public static RelationshipTypes types(RelationshipType... types) {
        return RelationshipTypes.of(List.of(types));
    }

    public static Constraints constraints(ConstraintDefinition... constraints) {
        return Constraints.of(List.of(constraints));
    }

    public static NodeLabel entity(String name, long count) {
        return label(name, count, LabelRole.ENTITY, null, List.of());
    }

    public static NodeLabel entity(String name, long count, Property... properties) {
        return label(name, count, LabelRole.ENTITY, null, List.of(), properties);
    }

    public static NodeLabel hierarchy(String name, long count, String parent) {
        return label(name, count, LabelRole.HIERARCHY, parent, List.of());
    }

    public static NodeLabel hierarchy(String name, long count, String parent, Property... properties) {
        return label(name, count, LabelRole.HIERARCHY, parent, List.of(), properties);
    }

    public static NodeLabel tag(String name, long count, String... hosts) {
        return label(name, count, LabelRole.TAG, null, List.of(hosts));
    }

    public static NodeLabel label(String name, long count, LabelRole role, String parent,
                                  List<String> hosts, Property... properties) {
        return new NodeLabel(name, new LabelStatistics(count, List.of()),
                Properties.of(List.of(properties)),
                new LabelClassification(role, parent, hosts),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
    }

    public static Property property(String name, String type, boolean nullable) {
        return property(name, List.of(type), nullable, DistinctCount.unknown());
    }

    public static Property exactProperty(String name, String type, boolean nullable, long count) {
        return property(name, List.of(type), nullable, DistinctCount.exact(count));
    }

    public static Property lowerBoundProperty(String name, String type, boolean nullable, long count) {
        return property(name, List.of(type), nullable, DistinctCount.lowerBound(count));
    }

    public static Property property(String name, List<String> types, boolean nullable,
                                    DistinctCount distinct) {
        return new Property(name, new PropertyStatistics(types, nullable, distinct),
                new Annotations("", ""));
    }

    public static Property withAnnotations(Property property, String description, String dataSource) {
        return property.withAnnotations(new Annotations(description, dataSource));
    }

    public static Connection connection(List<String> startLabels, List<String> endLabels, long count) {
        return new Connection(startLabels, endLabels, count);
    }

    public static RelationshipType relationship(String name, long count, Connection... connections) {
        return new RelationshipType(name, new RelationshipStatistics(count, List.of(connections)),
                Properties.empty(), null, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);
    }

    public static RelationshipType relationship(String name, long count, Properties properties,
                                                Connection... connections) {
        return new RelationshipType(name, new RelationshipStatistics(count, List.of(connections)),
                properties, null, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);
    }

    public static RelationshipType parameterised(String base, long count, List<String> instances,
                                                 List<String> exampleValues,
                                                 Connection... connections) {
        var pattern = new RelationshipPattern(
                List.of(new TypeParameter(0, exampleValues,
                        new ParameterAnnotations("v1", ""))),
                instances);
        return new RelationshipType(base, new RelationshipStatistics(count, List.of(connections)),
                Properties.empty(), pattern, new Annotations("", ""),
                new RelationshipDisplay(List.of()), false);
    }

    public static ConstraintDefinition nodeConstraint(String name, String type, String label,
                                                      String... properties) {
        return new ConstraintDefinition(name, type,
                new EntityTarget(EntityKind.NODE, List.of(label)),
                List.of(properties), new ConstraintStatistics(null));
    }

    public static ConstraintDefinition compositeConstraint(String name, String label,
                                                           String... properties) {
        return new ConstraintDefinition(name, "UNIQUENESS",
                new EntityTarget(EntityKind.NODE, List.of(label)),
                List.of(properties), new ConstraintStatistics(null));
    }

    public static ConstraintDefinition relationshipConstraint(String name, String type,
                                                              String relType, String... properties) {
        return new ConstraintDefinition(name, type,
                new EntityTarget(EntityKind.RELATIONSHIP, List.of(relType)),
                List.of(properties), new ConstraintStatistics(null));
    }

    public static SchemaIndex index(String name, String type, EntityKind kind, List<String> names,
                                    List<String> properties) {
        return new SchemaIndex(name, type, new EntityTarget(kind, names), properties,
                "ONLINE", 0L, "");
    }

    public static ViewDefinition view(String name, String description, List<String> labels,
                                      List<String> relationships, CanvasLayoutBuilder layout) {
        return new ViewDefinition(name, description, labels, relationships,
                layout == null ? null : layout.build());
    }

    public static ViewDefinition view(String name) {
        return new ViewDefinition(name);
    }

    public static Instant instant(String value) {
        return Instant.parse(value);
    }

    /**
     * The maintained normative legacy fixture, read through the same file boundary the
     * application uses.
     */
    public static SchemaDocument migratedDocument() {
        return readFixture("schemafile/legacy-v1-complete.json");
    }

    /**
     * The maintained normative current expectation for {@link #migratedDocument()}.
     */
    public static SchemaDocument currentExpectedDocument() {
        return readFixture("schemafile/current-v2-complete.json");
    }

    /**
     * Resolves a core test fixture on the app test classpath. The app POM includes the core
     * schema fixture directory as a test resource, so there is one literal copy only.
     */
    public static Path fixturePath(String resource) {
        var url = CurrentModelFixtures.class.getClassLoader().getResource(resource);
        if (url == null) {
            throw new IllegalStateException("Missing test fixture: " + resource);
        }
        try {
            return Path.of(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Invalid test fixture URI: " + resource, e);
        }
    }

    public static SchemaJson currentJson() {
        return new SchemaJson();
    }

    private static SchemaDocument readFixture(String resource) {
        try {
            return SchemaFiles.standard(currentJson()).read(fixturePath(resource));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot read test fixture: " + resource, e);
        }
    }

    /**
     * Small literal builder for a canvas layout. It collects positions and viewport settings and
     * then constructs the immutable record.
     */
    public static final class CanvasLayoutBuilder {

        private final Map<String, NodePosition> nodes = new java.util.LinkedHashMap<>();
        private final Map<String, List<NodePosition>> waypoints = new java.util.LinkedHashMap<>();
        private double zoom = 1.0;
        private double panX;
        private double panY;
        private String hierarchyMode;
        private String routeDirection;

        public CanvasLayoutBuilder node(String label, double x, double y) {
            nodes.put(label, new NodePosition(x, y));
            return this;
        }

        public CanvasLayoutBuilder waypoint(String edge, NodePosition... points) {
            waypoints.put(edge, List.of(points));
            return this;
        }

        public CanvasLayoutBuilder zoom(double zoom) {
            this.zoom = zoom;
            return this;
        }

        public CanvasLayoutBuilder pan(double panX, double panY) {
            this.panX = panX;
            this.panY = panY;
            return this;
        }

        public CanvasLayoutBuilder hierarchyMode(String hierarchyMode) {
            this.hierarchyMode = hierarchyMode;
            return this;
        }

        public CanvasLayoutBuilder routeDirection(String routeDirection) {
            this.routeDirection = routeDirection;
            return this;
        }

        public CanvasLayout build() {
            return new CanvasLayout(nodes, waypoints, zoom, panX, panY, hierarchyMode,
                    routeDirection);
        }
    }
}
