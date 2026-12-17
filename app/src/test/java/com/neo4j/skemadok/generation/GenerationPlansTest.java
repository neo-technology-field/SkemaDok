package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.neo4j.skemadok.testing.CurrentModelFixtures.compositeConstraint;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.constraints;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.entity;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.exactProperty;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.lowerBoundProperty;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.nodeConstraint;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.property;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cardinality planning from the authoritative constraint collection.
 */
class GenerationPlansTest {

    private static NodeLabel labelWith(String name, List<Property> properties,
                                       com.neo4j.skemadok.model.ConstraintDefinition... groups) {
        return entity(name, 0, properties.toArray(Property[]::new));
    }

    @Test
    void twoMemberGroupUsesALeadingCycleThatReproducesBothCounts() {
        var label = labelWith("Listing",
                List.of(exactProperty("src", "String", false, 2),
                        exactProperty("ext", "String", false, 3)),
                compositeConstraint("c", "Listing", "src", "ext"));
        var constraint = compositeConstraint("c", "Listing", "src", "ext");
        var uniqueness = constraints(constraint);

        var plans = GenerationPlans.forLabel(label, 6, uniqueness);

        assertEquals(GenerationMode.compositeMember(CompositeValueCycle.member(3, 2, 3)),
                plans.modeOf("src"));
        assertEquals(GenerationMode.compositeMember(CompositeValueCycle.leading(3)),
                plans.modeOf("ext"));
    }

    @Test
    void memberOrderInTheConstraintDoesNotDriveTheTraversal() {
        var label = labelWith("X",
                List.of(exactProperty("a", "String", false, 2),
                        exactProperty("b", "String", false, 3),
                        exactProperty("c", "String", false, 5)),
                compositeConstraint("c1", "X", "c", "b", "a"));
        var plans = GenerationPlans.forLabel(label, 30,
                constraints(compositeConstraint("c1", "X", "c", "b", "a")));

        assertEquals(GenerationMode.compositeMember(CompositeValueCycle.member(5, 2, 15)),
                plans.modeOf("a"));
        assertEquals(GenerationMode.compositeMember(CompositeValueCycle.member(5, 3, 5)),
                plans.modeOf("b"));
        assertEquals(GenerationMode.compositeMember(CompositeValueCycle.leading(5)),
                plans.modeOf("c"));
    }

    @Test
    void saturatedStrideStillProducesAnInRangeSlot() {
        var label = labelWith("X",
                List.of(exactProperty("a", "String", false, Long.MAX_VALUE / 2),
                        exactProperty("b", "String", false, 3),
                        exactProperty("c", "String", false, 2)),
                compositeConstraint("c", "X", "a", "b", "c"));
        var plans = GenerationPlans.forLabel(label, Long.MAX_VALUE,
                constraints(compositeConstraint("c", "X", "a", "b", "c")));

        assertEquals(GenerationMode.compositeMember(
                        CompositeValueCycle.leading(Long.MAX_VALUE / 2)),
                plans.modeOf("a"));
        assertEquals(GenerationMode.compositeMember(
                        CompositeValueCycle.member(Long.MAX_VALUE / 2, 3L, Long.MAX_VALUE / 2)),
                plans.modeOf("b"));
        assertEquals(GenerationMode.compositeMember(
                        CompositeValueCycle.member(Long.MAX_VALUE / 2, 2L, Long.MAX_VALUE)),
                plans.modeOf("c"));

        var slot = plans.modeOf("c").cycle().ordinal(Long.MAX_VALUE - 1);
        assertTrue(slot >= 0L && slot < 2L, "last follower slot out of range: " + slot);
    }

    @Test
    void requestBeyondTheProductFallsBack() {
        var label = labelWith("X",
                List.of(exactProperty("a", "String", false, 2),
                        exactProperty("b", "String", false, 3)),
                compositeConstraint("c", "X", "a", "b"));
        var plans = GenerationPlans.forLabel(label, Long.MAX_VALUE,
                constraints(compositeConstraint("c", "X", "a", "b")));

        assertEquals(GenerationMode.UNIQUE, plans.modeOf("a"));
        assertEquals(GenerationMode.UNIQUE, plans.modeOf("b"));
    }

    @Test
    void entityCountAtTheProductBoundaryStaysEligible() {
        var label = labelWith("Listing",
                List.of(exactProperty("src", "String", false, 2),
                        exactProperty("ext", "String", false, 3)),
                compositeConstraint("c", "Listing", "src", "ext"));

        var plans = GenerationPlans.forLabel(label, 6,
                constraints(compositeConstraint("c", "Listing", "src", "ext")));

        assertEquals(GenerationMode.Kind.COMPOSITE_MEMBER, plans.modeOf("src").kind());
    }

    @Test
    void entityCountPastTheProductForcesTheFallback() {
        var label = labelWith("Listing",
                List.of(exactProperty("src", "String", false, 2),
                        exactProperty("ext", "String", false, 3)),
                compositeConstraint("c", "Listing", "src", "ext"));
        var plans = GenerationPlans.forLabel(label, 7,
                constraints(compositeConstraint("c", "Listing", "src", "ext")));

        assertEquals(GenerationMode.UNIQUE, plans.modeOf("src"));
        assertEquals(GenerationMode.UNIQUE, plans.modeOf("ext"));
    }

    @Test
    void aLowerBoundMemberCountForcesTheFallback() {
        var label = labelWith("Listing",
                List.of(lowerBoundProperty("src", "String", false, 1000),
                        exactProperty("ext", "String", false, 3)),
                compositeConstraint("c", "Listing", "src", "ext"));
        var plans = GenerationPlans.forLabel(label, 6,
                constraints(compositeConstraint("c", "Listing", "src", "ext")));

        assertEquals(GenerationMode.UNIQUE, plans.modeOf("src"));
        assertEquals(GenerationMode.UNIQUE, plans.modeOf("ext"));
    }

    @Test
    void aMissingMemberCountForcesTheFallback() {
        var label = labelWith("Listing",
                List.of(property("src", "String", false),
                        exactProperty("ext", "String", false, 3)),
                compositeConstraint("c", "Listing", "src", "ext"));
        var plans = GenerationPlans.forLabel(label, 6,
                constraints(compositeConstraint("c", "Listing", "src", "ext")));

        assertEquals(GenerationMode.UNIQUE, plans.modeOf("src"));
        assertEquals(GenerationMode.UNIQUE, plans.modeOf("ext"));
    }

    @Test
    void aGroupMemberMissingFromTheLabelForcesTheFallback() {
        var label = labelWith("Listing",
                List.of(exactProperty("ext", "String", false, 3)),
                compositeConstraint("c", "Listing", "src", "ext"));
        var plans = GenerationPlans.forLabel(label, 6,
                constraints(compositeConstraint("c", "Listing", "src", "ext")));

        assertEquals(GenerationMode.UNIQUE, plans.modeOf("src"));
        assertEquals(GenerationMode.UNIQUE, plans.modeOf("ext"));
    }

    @Test
    void overlappingGroupsForceTheFallbackForAllTheirMembers() {
        var c1 = compositeConstraint("c1", "X", "a", "b");
        var c2 = compositeConstraint("c2", "X", "a", "c");
        var label = labelWith("X",
                List.of(exactProperty("a", "String", false, 2),
                        exactProperty("b", "String", false, 3),
                        exactProperty("c", "String", false, 5)),
                c1, c2);
        var plans = GenerationPlans.forLabel(label, 30, constraints(c1, c2));

        assertEquals(GenerationMode.UNIQUE, plans.modeOf("a"));
        assertEquals(GenerationMode.UNIQUE, plans.modeOf("b"));
        assertEquals(GenerationMode.UNIQUE, plans.modeOf("c"));
    }

    @Test
    void singlePropertyConstraintWinsOverGroupMembership() {
        var group = compositeConstraint("c", "Listing", "src", "ext");
        var single = nodeConstraint("c1", "UNIQUENESS", "Listing", "src");
        var label = labelWith("Listing",
                List.of(exactProperty("src", "String", false, 2),
                        exactProperty("ext", "String", false, 3)),
                group, single);
        var plans = GenerationPlans.forLabel(label, 6, constraints(group, single));

        assertEquals(GenerationMode.UNIQUE, plans.modeOf("src"));
        assertEquals(GenerationMode.compositeMember(CompositeValueCycle.leading(3)),
                plans.modeOf("ext"));
    }

    @Test
    void unconstrainedPropertyIsNone() {
        var group = compositeConstraint("c", "Listing", "src", "ext");
        var label = labelWith("Listing",
                List.of(exactProperty("src", "String", false, 2),
                        exactProperty("ext", "String", false, 3),
                        exactProperty("note", "String", false, 4)),
                group);
        var plans = GenerationPlans.forLabel(label, 6, constraints(group));

        assertEquals(GenerationMode.NONE, plans.modeOf("note"));
    }

    @Test
    void labelWithoutPropertiesYieldsNoneForEverything() {
        var plans = GenerationPlans.forLabel(entity("X", 10), 10, Constraints.empty());
        assertEquals(GenerationMode.NONE, plans.modeOf("anything"));
    }

    @Test
    void nullLabelYieldsNoneForEverything() {
        var plans = GenerationPlans.forLabel(null, 10, Constraints.empty());
        assertEquals(GenerationMode.NONE, plans.modeOf("anything"));
    }
}
