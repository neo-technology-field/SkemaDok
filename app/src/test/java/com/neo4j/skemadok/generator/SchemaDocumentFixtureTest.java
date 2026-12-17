package com.neo4j.skemadok.generator;

import com.neo4j.skemadok.model.NodePosition;
import com.neo4j.skemadok.schemafile.SchemaFormatException;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that the D01 fixture is the maintained 1.0 literal read by the real reader. It also
 * checks that the saved layout survives into the generator input.
 */
class SchemaDocumentFixtureTest {

    @Test
    void migratedFixtureMatchesTheNormativeCurrentExpectation() throws SchemaFormatException {
        var migrated = CurrentModelFixtures.migratedDocument();
        var expected = CurrentModelFixtures.currentExpectedDocument();
        var json = CurrentModelFixtures.currentJson();

        assertEquals(json.encode(expected), json.encode(migrated));
    }

    @Test
    void savedLayoutIsPresentOnTheDocumentDeliveredToGenerators() {
        var doc = SchemaDocumentFixture.migrated();
        var layout = doc.views().getFirst().getLayout();

        assertEquals(new NodePosition(300.0, 400.0), layout.getNodes().get("Employee"));
        assertEquals(new NodePosition(100.0, 200.0), layout.getNodes().get("Person"));
        assertEquals(new NodePosition(150.0, 180.0),
                layout.getEdgeWaypoints().get("KNOWS_--Person--Person").getFirst());
        assertEquals(0.75, layout.getZoom());
        assertEquals(12.0, layout.getPanX());
        assertEquals(-8.0, layout.getPanY());
        assertEquals("boxes", layout.getHierarchyMode());
        assertEquals("LR", layout.getRouteDirection());
    }
}
