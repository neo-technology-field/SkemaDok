package com.neo4j.skemadok.generation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Boundary contract for the half-open node ID range.
 */
class NodeIdRangeTest {

    @Test
    void startIsIncludedAndEndIsExcluded() {
        var range = new NodeIdRange(10, 15);

        assertEquals(5, range.size());
        assertTrue(range.contains(10));
        assertTrue(range.contains(14));
        assertFalse(range.contains(9));
        assertFalse(range.contains(15));
    }

    @Test
    void emptyRangeHasNoMembers() {
        var range = new NodeIdRange(10, 10);

        assertEquals(0, range.size());
        assertFalse(range.contains(10));
        assertFalse(range.contains(9));
        assertFalse(range.contains(11));
    }

    @Test
    void zeroStartIsValid() {
        var range = new NodeIdRange(0, 3);

        assertEquals(3, range.size());
        assertTrue(range.contains(0));
        assertFalse(range.contains(3));
    }

    @Test
    void negativeStartFailsAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new NodeIdRange(-1, 5));
    }

    @Test
    void reversedRangeFailsAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new NodeIdRange(6, 5));
    }
}
