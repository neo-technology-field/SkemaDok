package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the composite traversal on small domains. It covers every count combination from 1 to 5
 * for two- and three-member groups, with every row count up to the product of counts. Each case
 * asserts unique tuples and each member count.
 *
 * It also covers arithmetic edges that a captured count cannot produce but a hand-edited document can:
 * no negative slot and no division by zero.
 */
class CompositeValueCycleTest {

    private static final PlaceholderValueGenerator GENERATOR = new PlaceholderValueGenerator();

    @Test
    void twoMemberGroupsReproduceEveryCountForRowsUpToTheProduct() {
        assertEveryCombination(2);
    }

    @Test
    void threeMemberGroupsReproduceEveryCountForRowsUpToTheProduct() {
        assertEveryCombination(3);
    }

    @Test
    void extremeIndicesStayInRangeForTheLeadingMember() {
        var leading = CompositeValueCycle.leading(Long.MAX_VALUE);

        assertEquals(0L, leading.ordinal(0L));
        assertEquals(Long.MAX_VALUE - 1, leading.ordinal(Long.MAX_VALUE - 1));
        assertEquals(0L, leading.ordinal(Long.MAX_VALUE));
    }

    @Test
    void extremeIndicesStayInRangeForAFollowerWithASaturatedStride() {
        var follower = CompositeValueCycle.member(Long.MAX_VALUE, 2L, Long.MAX_VALUE);

        assertEquals(0L, follower.ordinal(0L));
        assertEquals(1L, follower.ordinal(Long.MAX_VALUE));
        assertEquals(0L, follower.ordinal(Long.MAX_VALUE - 1));
    }

    @Test
    void additionsAfterModuloNeverOverflowIntoNegativeSlots() {
        var saturated = CompositeValueCycle.member(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE);

        for (var index : new long[] {0L, 1L, Long.MAX_VALUE / 2, Long.MAX_VALUE - 1, Long.MAX_VALUE}) {
            var slot = saturated.ordinal(index);
            assertTrue(slot >= 0L && slot < Long.MAX_VALUE,
                    "slot out of range for index " + index + ": " + slot);
        }
    }

    @Test
    void modularAdditionSubtractsTheModulusInsteadOfOverflowing() {
        // A direct probe of the addition path: even with a stride of one, offset and shift are both Long.MAX_VALUE - 1 at the last index, so a plain `offset + shift` would wrap negative. The cycle must return (2 * (MAX - 1)) mod MAX = MAX - 2.
        var wrapping = CompositeValueCycle.member(Long.MAX_VALUE, Long.MAX_VALUE, 1L);

        assertEquals(0L, wrapping.ordinal(0L));
        assertEquals(2L, wrapping.ordinal(1L));
        assertEquals(Long.MAX_VALUE - 2, wrapping.ordinal(Long.MAX_VALUE - 1));
    }

    @Test
    void constructionRejectsAMissingModulusOrStride() {
        assertThrows(IllegalArgumentException.class, () -> CompositeValueCycle.leading(0L));
        assertThrows(IllegalArgumentException.class, () -> CompositeValueCycle.member(4L, 0L, 4L));
        assertThrows(IllegalArgumentException.class, () -> CompositeValueCycle.member(4L, 2L, 0L));
    }

    /**
     * Walks the cartesian product of count vectors {@code [1,5]^memberCount} and checks every
     * row count from zero to that vector's product.
     */
    private static void assertEveryCombination(int memberCount) {
        var counts = new long[memberCount];
        java.util.Arrays.fill(counts, 1L);
        while (true) {
            var combination = new ArrayList<Long>(memberCount);
            for (var count : counts) {
                combination.add(count);
            }
            assertCombination(combination);
            if (!advance(counts, 5L)) {
                return;
            }
        }
    }

    private static boolean advance(long[] digits, long max) {
        for (var i = digits.length - 1; i >= 0; i--) {
            if (digits[i] < max) {
                digits[i]++;
                return true;
            }
            digits[i] = 1L;
        }
        return false;
    }

    private static void assertCombination(List<Long> counts) {
        var names = memberNames(counts.size());
        long product = 1L;
        for (var count : counts) {
            product *= count;
        }
        for (long rows = 0; rows <= product; rows++) {
            var context = "counts=" + counts + ", rows=" + rows;
            var label = label(names, counts);
            var reversed = new ArrayList<>(names);
            java.util.Collections.reverse(reversed);
            var constraint = com.neo4j.skemadok.testing.CurrentModelFixtures
                    .compositeConstraint("c", "X", reversed.toArray(String[]::new));
            var plans = GenerationPlans.forLabel(label, rows, Constraints.of(List.of(constraint)));

            for (var name : names) {
                assertEquals(GenerationMode.Kind.COMPOSITE_MEMBER, plans.modeOf(name).kind(),
                        "expected a composite cycle for " + name + " (" + context + ")");
            }

            var tuples = new HashSet<String>();
            var valuesByName = new ArrayList<Set<Object>>();
            for (var ignored : names) {
                valuesByName.add(new HashSet<>());
            }
            for (long row = 0; row < rows; row++) {
                var tuple = new StringBuilder();
                for (var member = 0; member < names.size(); member++) {
                    var property = label.properties().values().get(member);
                    var value = GENERATOR.generate("X", property, row,
                            plans.modeOf(property.name()));
                    valuesByName.get(member).add(value);
                    tuple.append(value).append('|');
                }
                tuples.add(tuple.toString());
            }

            assertEquals(rows, tuples.size(), "tuples must stay unique (" + context + ")");
            for (var member = 0; member < names.size(); member++) {
                assertEquals(Math.min(rows, counts.get(member)), valuesByName.get(member).size(),
                        names.get(member) + " must realise min(rows, count) (" + context + ")");
            }
        }
    }

    private static List<String> memberNames(int memberCount) {
        var names = new ArrayList<String>(memberCount);
        for (var i = 0; i < memberCount; i++) {
            names.add(String.valueOf((char) ('a' + i)));
        }
        return names;
    }

    /**
     * Builds a label with the group in reverse name order. The cases show that constraint member order
     * does not drive the traversal.
     */
    private static NodeLabel label(List<String> names, List<Long> counts) {
        var properties = new ArrayList<Property>();
        for (var i = 0; i < names.size(); i++) {
            properties.add(com.neo4j.skemadok.testing.CurrentModelFixtures
                    .exactProperty(names.get(i), "String", false, counts.get(i)));
        }
        return com.neo4j.skemadok.testing.CurrentModelFixtures.entity(
                "X", 0L, properties.toArray(Property[]::new));
    }
}
