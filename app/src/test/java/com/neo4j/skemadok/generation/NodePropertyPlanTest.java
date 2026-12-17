package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for shared root-first property resolution. No Neo4j connection required.
 */
class NodePropertyPlanTest {

    private static Property prop(String name, String type, Long distinct) {
        return distinct == null
                ? com.neo4j.skemadok.testing.CurrentModelFixtures.property(name, type, true)
                : com.neo4j.skemadok.testing.CurrentModelFixtures
                .exactProperty(name, type, true, distinct);
    }

    private static NodeLabel label(String name, LabelRole role, Property... properties) {
        return com.neo4j.skemadok.testing.CurrentModelFixtures.label(
                name, 10, role, null, List.of(), properties);
    }

    @Test
    void duplicatePropertyNamesKeepTheRootDefinition() {
        var rootCode = prop("code", "String", 6L);
        var rootName = prop("name", "String", 6L);
        var childCode = prop("code", "Long", 2L);
        var childBadge = prop("badge", "String", 3L);
        var labels = Map.of(
                "Person", label("Person", LabelRole.ENTITY, rootCode, rootName),
                "Employee", label("Employee", LabelRole.HIERARCHY, childCode, childBadge));

        var plan = NodePropertyPlan.forBucket(List.of("Person", "Employee"), labels);

        assertEquals(3, plan.entries().size());
        assertEquals(new NodePropertyPlan.Entry("Person", rootCode), plan.entries().get(0));
        assertEquals(new NodePropertyPlan.Entry("Person", rootName), plan.entries().get(1));
        assertEquals(new NodePropertyPlan.Entry("Employee", childBadge), plan.entries().get(2));
        assertTrue(plan.entries().stream().noneMatch(e -> e.property().equals(childCode)),
                "the child's duplicate definition must not appear");
    }

    @Test
    void entriesFollowTheRootToLeafChainOrder() {
        var personProps = new Property[]{prop("personId", "String", 10L)};
        var employeeProps = new Property[]{prop("employeeId", "String", 4L)};
        var managerProps = new Property[]{prop("managerId", "String", 2L)};
        var labels = Map.of(
                "Person", label("Person", LabelRole.ENTITY, personProps),
                "Employee", label("Employee", LabelRole.HIERARCHY, employeeProps),
                "Manager", label("Manager", LabelRole.HIERARCHY, managerProps));

        var plan = NodePropertyPlan.forBucket(List.of("Person", "Employee", "Manager"), labels);

        assertEquals(List.of("Person", "Employee", "Manager"),
                plan.entries().stream().map(NodePropertyPlan.Entry::owningLabel).toList());
    }

    @Test
    void duplicateDefinitionAcrossThreeLevelsKeepsTheFirst() {
        var rootProp = prop("label", "String", 6L);
        var middleProp = prop("label", "Long", 3L);
        var leafProp = prop("label", "Date", 1L);
        var labels = Map.of(
                "A", label("A", LabelRole.ENTITY, rootProp),
                "B", label("B", LabelRole.HIERARCHY, middleProp),
                "C", label("C", LabelRole.HIERARCHY, leafProp));

        var plan = NodePropertyPlan.forBucket(List.of("A", "B", "C"), labels);

        assertEquals(1, plan.entries().size());
        assertEquals(new NodePropertyPlan.Entry("A", rootProp), plan.entries().getFirst());
    }

    @Test
    void missingLabelAndMissingPropertyListContributeNothing() {
        var known = prop("known", "String", 2L);
        var labels = Map.of(
                "Known", label("Known", LabelRole.ENTITY, known),
                "NoProperties", com.neo4j.skemadok.testing.CurrentModelFixtures.entity("NoProperties", 5));

        var plan = NodePropertyPlan.forBucket(List.of("Known", "Unknown", "NoProperties"), labels);

        assertEquals(List.of(new NodePropertyPlan.Entry("Known", known)), plan.entries());
    }

    @Test
    void bucketWithoutPropertiesResolvesToAnEmptyPlan() {
        var labels = Map.of("Plain", label("Plain", LabelRole.ENTITY));

        var plan = NodePropertyPlan.forBucket(List.of("Plain"), labels);

        assertTrue(plan.isEmpty());
        assertTrue(plan.entries().isEmpty());
    }

    @Test
    void resolvedEntriesAreImmutable() {
        var labels = Map.of("Plain", label("Plain", LabelRole.ENTITY, prop("id", "String", 1L)));

        var plan = NodePropertyPlan.forBucket(List.of("Plain"), labels);

        assertThrows(UnsupportedOperationException.class,
                () -> plan.entries().add(plan.entries().getFirst()));
    }
}
