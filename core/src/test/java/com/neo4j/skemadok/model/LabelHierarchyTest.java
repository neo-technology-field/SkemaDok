package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Covers the pure label hierarchy resolution: root-first chains and the diagnostic text for
 * broken chains.
 */
class LabelHierarchyTest {

    private static NodeLabel label(String name, LabelRole role, String parent) {
        return label(name, role, parent, false);
    }

    private static NodeLabel label(String name, LabelRole role, String parent, boolean removed) {
        return new NodeLabel(
                name,
                new LabelStatistics(0, List.of()),
                Properties.empty(),
                new LabelClassification(role, parent, List.of()),
                new Annotations("", ""),
                new LabelDisplay(null, List.of()),
                removed);
    }

    private static String errorMessage(LabelHierarchy.Result result) {
        return assertInstanceOf(LabelHierarchy.Error.class, result).message();
    }

    @Test
    void multiLevelChainIsRootFirst() {
        var labels = NodeLabels.of(List.of(
                label("Root", LabelRole.ENTITY, null),
                label("Mid", LabelRole.HIERARCHY, "Root"),
                label("Leaf", LabelRole.HIERARCHY, "Mid")));

        var result = LabelHierarchy.chainOf(labels, "Leaf");

        var chain = assertInstanceOf(LabelHierarchy.Chain.class, result);
        assertEquals(List.of("Root", "Mid", "Leaf"), chain.labels());
    }

    @Test
    void entityStartReturnsSingletonChain() {
        var labels = NodeLabels.of(List.of(label("Person", LabelRole.ENTITY, null)));

        var result = LabelHierarchy.chainOf(labels, "Person");

        var chain = assertInstanceOf(LabelHierarchy.Chain.class, result);
        assertEquals(List.of("Person"), chain.labels());
    }

    @Test
    void hierarchyWithoutParentReportsMissingTarget() {
        var labels = NodeLabels.of(List.of(label("X", LabelRole.HIERARCHY, null)));

        assertEquals(
                "HIERARCHY label 'X' has no 'extends' target (encountered while resolving 'X')",
                errorMessage(LabelHierarchy.chainOf(labels, "X")));
    }

    @Test
    void missingParentReportsDoesNotExistOrIsRemoved() {
        var labels = NodeLabels.of(List.of(label("X", LabelRole.HIERARCHY, "Y")));

        assertEquals(
                "HIERARCHY label 'X' extends 'Y' which does not exist or is removed",
                errorMessage(LabelHierarchy.chainOf(labels, "X")));
    }

    @Test
    void removedParentReportsDoesNotExistOrIsRemoved() {
        var labels = NodeLabels.of(List.of(
                label("X", LabelRole.HIERARCHY, "Y"),
                label("Y", LabelRole.ENTITY, null, true)));

        assertEquals(
                "HIERARCHY label 'X' extends 'Y' which does not exist or is removed",
                errorMessage(LabelHierarchy.chainOf(labels, "X")));
    }

    @Test
    void chainEndingAtTagReportsTagRoot() {
        var labels = NodeLabels.of(List.of(
                label("X", LabelRole.HIERARCHY, "Y"),
                label("Y", LabelRole.TAG, null)));

        assertEquals(
                "HIERARCHY label 'X' extends chain ends at TAG label 'Y'; expected an ENTITY root",
                errorMessage(LabelHierarchy.chainOf(labels, "X")));
    }

    @Test
    void cycleReportsTheVisitedPath() {
        var labels = NodeLabels.of(List.of(
                label("A", LabelRole.HIERARCHY, "B"),
                label("B", LabelRole.HIERARCHY, "A")));

        assertEquals(
                "HIERARCHY label 'A' has a cycle in its extends chain: A -> B -> A",
                errorMessage(LabelHierarchy.chainOf(labels, "A")));
    }

    @Test
    void unknownStartReturnsDoesNotExistOrIsRemoved() {
        var labels = NodeLabels.of(List.of(label("Person", LabelRole.ENTITY, null)));

        assertEquals(
                "HIERARCHY label 'Missing' does not exist or is removed",
                errorMessage(LabelHierarchy.chainOf(labels, "Missing")));
    }

    @Test
    void removedStartReturnsDoesNotExistOrIsRemoved() {
        var labels = NodeLabels.of(List.of(
                label("Person", LabelRole.ENTITY, null, true)));

        assertEquals(
                "HIERARCHY label 'Person' does not exist or is removed",
                errorMessage(LabelHierarchy.chainOf(labels, "Person")));
    }

    @Test
    void deeperMissingParentUsesFailingAndMissingNames() {
        var labels = NodeLabels.of(List.of(
                label("A", LabelRole.HIERARCHY, "B"),
                label("B", LabelRole.HIERARCHY, "Missing")));

        assertEquals(
                "HIERARCHY label 'B' extends 'Missing' which does not exist or is removed",
                errorMessage(LabelHierarchy.chainOf(labels, "A")));
    }

    @Test
    void resolvedChainLabelsAreImmutable() {
        var labels = NodeLabels.of(List.of(label("Person", LabelRole.ENTITY, null)));

        var chain = assertInstanceOf(LabelHierarchy.Chain.class,
                LabelHierarchy.chainOf(labels, "Person"));

        assertThrows(UnsupportedOperationException.class,
                () -> chain.labels().add("Employee"));
    }
}
