package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the representative sampling rule for parameterised relationship groups.
 */
class GroupRepresentativesTest {

    @Test
    void smallSlotsPickOneRepresentativePerDistinctValue() {
        var members = List.of("REL_A_1", "REL_A_2", "REL_B_1");

        var representatives = GroupRepresentatives.select("REL", members);

        assertEquals(
                List.of("REL_A_1", "REL_B_1", "REL_A_2"),
                List.copyOf(representatives));
    }

    @Test
    void slotsWithTenOrMoreValuesAreIgnored() {
        var members = new ArrayList<String>();
        for (int i = 0; i < 10; i++) {
            members.add("REL_A_V" + i);
        }
        for (int i = 0; i < 10; i++) {
            members.add("REL_B_V" + i);
        }

        var representatives = GroupRepresentatives.select("REL", members);

        assertEquals(
                List.of("REL_A_V0", "REL_B_V0"),
                List.copyOf(representatives));
    }

    @Test
    void slotWithNineDistinctValuesSelectsAllNineInOrder() {
        var members = List.of(
                "REL_V0", "REL_V1", "REL_V2", "REL_V3", "REL_V4",
                "REL_V5", "REL_V6", "REL_V7", "REL_V8");

        var representatives = GroupRepresentatives.select("REL", members);

        assertEquals(members, List.copyOf(representatives));
    }

    @Test
    void fallsBackToFirstThreeNamesWhenNoSlotQualifies() {
        var members = List.of(
                "REL_V0", "REL_V1", "REL_V2", "REL_V3", "REL_V4",
                "REL_V5", "REL_V6", "REL_V7", "REL_V8", "REL_V9");

        var representatives = GroupRepresentatives.select("REL", members);

        assertEquals(
                List.of("REL_V0", "REL_V1", "REL_V2"),
                List.copyOf(representatives));
    }

    @Test
    void selectionOrderIsDeterministic() {
        var members = List.of("REL_A_1", "REL_A_2", "REL_B_1");

        var first = GroupRepresentatives.select("REL", members);
        var second = GroupRepresentatives.select("REL", members);

        assertEquals(List.copyOf(first), List.copyOf(second));
    }

    @Test
    void resultIsUnmodifiable() {
        var representatives = GroupRepresentatives.select("REL", List.of("REL_A", "REL_B"));

        assertThrows(UnsupportedOperationException.class, () -> representatives.add("REL_C"));
    }

    @Test
    void emptyMemberListYieldsEmptySet() {
        var representatives = GroupRepresentatives.select("REL", List.of());

        assertTrue(representatives.isEmpty());
    }
}
