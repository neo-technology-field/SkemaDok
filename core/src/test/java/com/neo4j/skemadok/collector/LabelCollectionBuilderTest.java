package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.Properties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for assembling typed label evidence from scan rows. No Neo4j connection required.
 */
class LabelCollectionBuilderTest {

    private static LabelCollectionBuilder builder() {
        var builder = new LabelCollectionBuilder();
        builder.registerLabel("Person", 10, Properties.empty());
        builder.registerLabel("Employee", 4, Properties.empty());
        return builder;
    }

    @Test
    void buildsOneEvidenceEntryPerLabelWithoutOverlaps() {
        var evidence = builder().buildEvidence();

        assertEquals(2, evidence.size());
        assertEquals(10, evidence.get("Person").statistics().nodeCount());
        assertEquals(0, evidence.get("Person").nodesWithOtherLabels());
        assertTrue(evidence.get("Person").overlaps().isEmpty());
        assertEquals(4, evidence.get("Employee").statistics().nodeCount());
    }

    @Test
    void diagonalRowSetsNodesWithOtherLabels() {
        var builder = builder();
        builder.addMultiLabelNodes("Person", 6L);

        var evidence = builder.buildEvidence().get("Person");

        assertEquals(6, evidence.nodesWithOtherLabels());
        assertEquals(4, evidence.standaloneNodes());
    }

    @Test
    void pairRowSetsBothDirectionsAndSortedCoLabels() {
        var builder = builder();
        builder.addOverlap("Person", "Employee", 3L);

        var evidence = builder.buildEvidence();

        assertEquals(3, evidence.get("Person").overlaps().countWith("Employee"));
        assertEquals(3, evidence.get("Employee").overlaps().countWith("Person"));
        assertEquals(List.of("Employee"), evidence.get("Person").statistics().coLabels());
    }

    @Test
    void pairRowIsOrderIndependent() {
        var builder = builder();
        builder.addOverlap("Employee", "Person", 3L);

        var evidence = builder.buildEvidence();

        assertEquals(3, evidence.get("Person").overlaps().countWith("Employee"));
    }

    @Test
    void rejectsUnknownLabel() {
        assertThrows(IllegalArgumentException.class,
                () -> builder().addOverlap("Person", "Company", 1L));
    }

    @Test
    void rejectsDuplicatePairRegardlessOfOrder() {
        var builder = builder();
        builder.addOverlap("Person", "Employee", 3L);

        assertThrows(IllegalArgumentException.class,
                () -> builder.addOverlap("Employee", "Person", 3L));
    }

    @Test
    void rejectsDuplicateDiagonalIncludingARepeatedZero() {
        var builder = builder();
        builder.addMultiLabelNodes("Person", 0L);

        assertThrows(IllegalArgumentException.class,
                () -> builder.addMultiLabelNodes("Person", 0L));
    }

    @Test
    void rejectsSelfOverlap() {
        assertThrows(IllegalArgumentException.class,
                () -> builder().addOverlap("Person", "Person", 1L));
    }

    @Test
    void rejectsNegativeRowCounts() {
        assertThrows(IllegalArgumentException.class,
                () -> builder().addOverlap("Person", "Employee", -1L));
        assertThrows(IllegalArgumentException.class,
                () -> builder().addMultiLabelNodes("Person", -1L));
    }

    @Test
    void rejectsDuplicateRegistrationAndNegativeNodeCount() {
        assertThrows(IllegalArgumentException.class,
                () -> builder().registerLabel("Person", 1, Properties.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> builder().registerLabel("Company", -1, Properties.empty()));
    }

    @Test
    void rejectsBlankRegistrationBeforeChangingAnyState() {
        var builder = builder();

        assertThrows(IllegalArgumentException.class,
                () -> builder.registerLabel("", 1, Properties.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> builder.registerLabel("  \n ", 1, Properties.empty()));

        var evidence = builder.buildEvidence();
        assertEquals(2, evidence.size());
        assertEquals(10, evidence.get("Person").statistics().nodeCount());
        builder.addOverlap("Person", "Employee", 1L);
        assertEquals(1, builder.buildEvidence().get("Person").overlaps().countWith("Employee"));
    }

    @Test
    void preservesAValidNonBlankLabelNameExactly() {
        var builder = new LabelCollectionBuilder();

        builder.registerLabel(" Person ", 3, Properties.empty());

        assertEquals(3, builder.buildEvidence().get(" Person ").statistics().nodeCount());
    }

    @Test
    void m03UnclampedEvidenceSurvivesConstruction() {
        var builder = new LabelCollectionBuilder();
        builder.registerLabel("Person", 2, Properties.empty());
        builder.registerLabel("Employee", 3, Properties.empty());
        builder.addMultiLabelNodes("Person", 3L);
        builder.addOverlap("Person", "Employee", 3L);

        var evidence = builder.buildEvidence();
        var person = evidence.get("Person");

        assertEquals(-1, person.standaloneNodes());
        assertEquals(1.5, person.containmentOf("Employee"));
    }

    @Test
    void zeroPopulationWithoutOverlapsRemainsPresent() {
        var builder = new LabelCollectionBuilder();
        builder.registerLabel("Phantom", 0, Properties.empty());

        var evidence = builder.buildEvidence();

        assertEquals(1, evidence.size());
        assertTrue(evidence.get("Phantom").overlaps().isEmpty());
        assertEquals(0.0, evidence.get("Phantom").containmentOf("Person"));
    }
}
