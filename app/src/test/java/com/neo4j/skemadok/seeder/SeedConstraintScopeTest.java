package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.bulk.BulkParquetExporter;
import com.neo4j.skemadok.cli.SeedBulkCommand;
import com.neo4j.skemadok.generator.FreemarkerRenderer;
import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.EntityKind;
import com.neo4j.skemadok.model.EntityTarget;
import com.neo4j.skemadok.model.ConstraintStatistics;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.neo4j.driver.Driver;
import picocli.CommandLine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.neo4j.skemadok.testing.CurrentModelFixtures.entity;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.exactProperty;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.hierarchy;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.property;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.tag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Guards both seed entry paths against constraints whose generation modes would be ignored. */
class SeedConstraintScopeTest {

    enum Scope {
        CHILD_COMPOSITE, CHILD_KEY, CHILD_REDECLARED, TAG_COMPOSITE, TAG_KEY
    }

    @ParameterizedTest
    @EnumSource(Scope.class)
    void planningRejectsConstraintsOnPropertiesOwnedByAnotherLabel(Scope scope) {
        var error = assertThrows(IllegalStateException.class,
                () -> new SchemaSeeder().plan(schema(scope), SeedOptions.defaults()));
        assertTrue(error.getMessage().contains(scope.name().startsWith("TAG") ? "Flag" : "Child"));
        assertTrue(error.getMessage().contains("a"));
        assertTrue(error.getMessage().contains("own"), error.getMessage());
    }

    @ParameterizedTest
    @EnumSource(Scope.class)
    void boltEntryRejectsBeforeOpeningASessionOrDroppingData(Scope scope) {
        var driver = mock(Driver.class);
        assertThrows(IllegalStateException.class,
                () -> new SchemaSeeder().seed(driver, schema(scope),
                        SeedOptions.defaults().withDrop(true)));
        verifyNoInteractions(driver);
    }

    @ParameterizedTest
    @EnumSource(Scope.class)
    void bulkEntryRejectsBeforeCreatingTheExportDirectory(Scope scope, @TempDir Path dir)
            throws Exception {
        var files = SchemaFiles.standard(new SchemaJson());
        var source = dir.resolve("synthetic.json");
        files.write(source, schema(scope));
        var output = dir.resolve("export");
        var command = new SeedBulkCommand(new SchemaSeeder(),
                new BulkParquetExporter(mock(FreemarkerRenderer.class)), files);

        assertEquals(1, new CommandLine(command).execute(source.toString(), "-o", output.toString()));
        assertFalse(Files.exists(output), "planning must fail before the exporter creates any files");
    }

    private static SchemaDocument schema(Scope scope) {
        var base = entity("Base", 10,
                exactProperty("a", "String", true, 2),
                exactProperty("b", "String", true, 4));
        var child = hierarchy("Child", 6, "Base", property("detail", "String", true));
        var flag = tag("Flag", 6, "Base");

        if (scope == Scope.CHILD_REDECLARED) {
            child = hierarchy("Child", 6, "Base",
                    exactProperty("a", "String", true, 2),
                    exactProperty("b", "String", true, 4),
                    property("detail", "String", true));
        }

        var target = scope.name().startsWith("TAG") ? "Flag" : "Child";
        var kind = scope.name().startsWith("TAG") ? EntityKind.NODE : EntityKind.NODE;
        var members = scope == Scope.CHILD_KEY || scope == Scope.TAG_KEY
                ? List.of("a") : List.of("a", "b");
        var type = members.size() == 1 ? "NODE_KEY" : "NODE_PROPERTY_UNIQUENESS";
        var constraint = new ConstraintDefinition("scope", type,
                new EntityTarget(kind, List.of(target)), members,
                new ConstraintStatistics(null));

        return new SchemaDocument(null, null,
                new com.neo4j.skemadok.model.DatabaseMetadata("", "neo4j", "5.26.0"),
                NodeLabels.of(List.of(base, child, flag)), RelationshipTypes.empty(),
                Constraints.of(List.of(constraint)), List.of(), List.of());
    }
}
