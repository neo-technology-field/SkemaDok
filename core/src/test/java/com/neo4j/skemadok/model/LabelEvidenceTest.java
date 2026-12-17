package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the temporary per-label collection evidence, including the acceptance cases
 * M02, M03 and the zero-evidence half of M04. Role inference itself belongs to the next
 * task, so only the evidence that inference will consume is asserted here.
 */
class LabelEvidenceTest {

    // M02: asymmetric overlaps are rejected 

    @Test
    void asymmetricOverlapCountsAreRejected() {
        var person = evidence("Person", 5, 1, List.of("Employee"), new LabelOverlap("Employee", 2));
        var employee = evidence("Employee", 5, 1, List.of("Person"), new LabelOverlap("Person", 1));

        var failure = assertThrows(IllegalArgumentException.class,
                () -> LabelEvidenceSet.of(List.of(person, employee)));

        assertTrue(failure.getMessage().contains("Person"));
        assertTrue(failure.getMessage().contains("Employee"));
    }

    @Test
    void anOverlapWithoutItsReverseEntryIsRejected() {
        var person = evidence("Person", 5, 1, List.of("Employee"), new LabelOverlap("Employee", 2));
        var employee = evidence("Employee", 5, 1, List.of());

        assertThrows(IllegalArgumentException.class,
                () -> LabelEvidenceSet.of(List.of(person, employee)));
    }

    @Test
    void aMissingReverseEntryIsRejectedEvenWhenTheForwardCountIsZero() {
        var a = evidence("A", 1, 0, List.of("B"), new LabelOverlap("B", 0));
        var b = evidence("B", 1, 0, List.of());

        var failure = assertThrows(IllegalArgumentException.class,
                () -> LabelEvidenceSet.of(List.of(a, b)));

        assertTrue(failure.getMessage().contains("A"));
        assertTrue(failure.getMessage().contains("B"));
    }

    @Test
    void explicitSymmetricZeroCountsAreAccepted() {
        var a = evidence("A", 1, 0, List.of("B"), new LabelOverlap("B", 0));
        var b = evidence("B", 1, 0, List.of("A"), new LabelOverlap("A", 0));

        var evidenceSet = LabelEvidenceSet.of(List.of(a, b));

        assertEquals(0L, a.overlaps().countWith("B"));
        assertEquals(0L, b.overlaps().countWith("A"));
        assertEquals(2, evidenceSet.size());
    }

    @Test
    void anOverlapToAnAbsentLabelIsRejected() {
        var person = evidence("Person", 5, 1, List.of("Ghost"), new LabelOverlap("Ghost", 2));

        var failure = assertThrows(IllegalArgumentException.class,
                () -> LabelEvidenceSet.of(List.of(person)));

        assertTrue(failure.getMessage().contains("Ghost"));
    }

    // M03: unclamped concurrency evidence 

    @Test
    void evidenceMayExceedIndependentlyCollectedTotals() {
        var person = evidence("Person", 2, 3, List.of("Employee"), new LabelOverlap("Employee", 3));
        var employee = evidence("Employee", 3, 5, List.of("Person"), new LabelOverlap("Person", 3));

        var evidenceSet = LabelEvidenceSet.of(List.of(person, employee));

        assertEquals(-1L, person.standaloneNodes());
        assertEquals(1.5, person.containmentOf("Employee"), 0.0);
        assertEquals(-2L, employee.standaloneNodes());
        assertEquals(1.0, employee.containmentOf("Person"), 0.0);
        assertEquals(2, evidenceSet.size());
    }

    @Test
    void standaloneNodesAreNodeCountMinusMultiLabelCount() {
        var person = evidence("Person", 10, 4, List.of());

        assertEquals(6L, person.standaloneNodes());
    }

    // M04: zero-evidence labels remain present 

    @Test
    void zeroPopulationLabelWithoutOverlapsRemainsPresent() {
        var ghost = evidence("Ghost", 0, 0, List.of());

        var evidenceSet = LabelEvidenceSet.of(List.of(ghost));

        assertTrue(evidenceSet.find("Ghost").isPresent());
        assertEquals(0L, ghost.standaloneNodes());
        assertEquals(0.0, ghost.containmentOf("Person"), 0.0);
    }

    @Test
    void selfContainmentIsOneForAPositivePopulation() {
        var person = evidence("Person", 5, 0, List.of());

        assertEquals(1.0, person.containmentOf("Person"), 0.0);
        assertEquals(0.0, evidence("Ghost", 0, 0, List.of()).containmentOf("Ghost"), 0.0);
    }

    @Test
    void missingOverlapCountsAsZero() {
        var person = evidence("Person", 5, 0, List.of());

        assertEquals(0L, person.overlaps().countWith("Employee"));
        assertEquals(0L, person.overlaps().countWith(null));
    }

    // overlap invariants 

    @Test
    void overlapNamesMustMatchTheCollectedCoLabels() {
        assertThrows(IllegalArgumentException.class,
                () -> evidence("Person", 5, 1, List.of("Employee")));
        assertThrows(IllegalArgumentException.class,
                () -> evidence("Person", 5, 1, List.of(), new LabelOverlap("Employee", 1)));
    }

    @Test
    void selfOverlapsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> evidence("Person", 5, 1, List.of("Person"), new LabelOverlap("Person", 1)));
    }

    @Test
    void duplicateOverlapsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> LabelOverlaps.of(List.of(
                        new LabelOverlap("Employee", 1),
                        new LabelOverlap("Employee", 2))));
    }

    @Test
    void overlapAndEvidenceCountsMustBeNonNegative() {
        assertThrows(IllegalArgumentException.class, () -> new LabelOverlap("Employee", -1));
        assertThrows(IllegalArgumentException.class,
                () -> evidence("Person", 1, -1, List.of()));
    }

    @Test
    void overlapValuesAreSortedAndImmutable() {
        var overlaps = LabelOverlaps.of(List.of(
                new LabelOverlap("Zulu", 1),
                new LabelOverlap("Alpha", 2)));

        assertEquals(List.of("Alpha", "Zulu"),
                overlaps.values().stream().map(LabelOverlap::label).toList());
        assertFalse(overlaps.isEmpty());
        assertEquals(2, overlaps.size());
        assertThrows(UnsupportedOperationException.class, () -> overlaps.values().clear());
        assertEquals(overlaps, LabelOverlaps.of(List.of(
                new LabelOverlap("Alpha", 2),
                new LabelOverlap("Zulu", 1))));
        assertEquals(overlaps.hashCode(), LabelOverlaps.of(List.of(
                new LabelOverlap("Alpha", 2),
                new LabelOverlap("Zulu", 1))).hashCode());
    }

    // evidence-set identity and lookup 

    @Test
    void evidenceValuesAreSortedImmutableAndCompareByValue() {
        var alpha = evidence("Alpha", 1, 0, List.of());
        var zulu = evidence("Zulu", 1, 0, List.of());

        var first = LabelEvidenceSet.of(List.of(zulu, alpha));
        var second = LabelEvidenceSet.of(List.of(alpha, zulu));

        assertEquals(List.of("Alpha", "Zulu"),
                first.values().stream().map(LabelEvidence::label).toList());
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertThrows(UnsupportedOperationException.class, () -> first.values().clear());
        assertEquals(alpha, first.get("Alpha"));
        assertTrue(first.find("Missing").isEmpty());
    }

    @Test
    void duplicateEvidenceNamesAreRejected() {
        var first = evidence("Person", 1, 0, List.of());
        var second = evidence("Person", 2, 0, List.of());

        var failure = assertThrows(IllegalArgumentException.class,
                () -> LabelEvidenceSet.of(List.of(first, second)));

        assertTrue(failure.getMessage().contains("Person"));
    }

    @Test
    void unknownEvidenceLookupsUseTheElementNoun() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> LabelEvidenceSet.empty().get("Missing"));

        assertEquals("Unknown label evidence: Missing", failure.getMessage());
    }

    @Test
    void suppliedEvidenceListsAreDefensivelyCopied() {
        var supplied = new ArrayList<>(List.of(evidence("Person", 1, 0, List.of())));
        var evidenceSet = LabelEvidenceSet.of(supplied);

        supplied.clear();

        assertEquals(List.of("Person"),
                evidenceSet.values().stream().map(LabelEvidence::label).toList());
    }

    @Test
    void collectionsRejectNullValues() {
        assertThrows(NullPointerException.class, () -> LabelEvidenceSet.of(null));
        assertThrows(NullPointerException.class, () -> LabelOverlaps.of(null));
        assertThrows(NullPointerException.class,
                () -> LabelEvidenceSet.of(java.util.Arrays.asList(evidence("Person", 1, 0, List.of()), null)));
    }

    // fixtures 

    private static LabelEvidence evidence(String label, long nodeCount, long nodesWithOtherLabels,
            List<String> coLabels, LabelOverlap... overlaps) {
        return new LabelEvidence(
                label,
                new LabelStatistics(nodeCount, coLabels),
                Properties.empty(),
                nodesWithOtherLabels,
                LabelOverlaps.of(List.of(overlaps)));
    }
}
