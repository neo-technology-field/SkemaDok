package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.PropertyInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the distinct-value-count helper logic. No Neo4j connection required.
 */
class DistinctValueCounterTest {

    // ---- isArrayType ---------------------------------------------------------

    @Test
    void scalarTypeIsNotArrayType() {
        assertFalse(DistinctValueCounter.isArrayType(List.of("String")));
    }

    @Test
    void stringArrayTypeIsArrayType() {
        assertTrue(DistinctValueCounter.isArrayType(List.of("StringArray")));
    }

    @Test
    void anyArrayTypeAmongMultipleTypesIsArrayType() {
        // Schema drift: same property observed as both a scalar and an array across nodes.
        assertTrue(DistinctValueCounter.isArrayType(List.of("Long", "LongArray")));
    }

    @Test
    void emptyTypesIsNotArrayType() {
        assertFalse(DistinctValueCounter.isArrayType(List.of()));
    }

    // ---- applyCount ------------------------------------------------------------

    @Test
    void countUnderCapIsExactAndNotCapped() {
        var property = new PropertyInfo("status", List.of("String"), false);
        var result = DistinctValueCounter.applyCount(property, 3, 1000);
        assertEquals(3L, result.distinctValueCount());
        assertFalse(result.distinctValueCountCapped());
    }

    @Test
    void countAtCapIsExactAndNotCapped() {
        var property = new PropertyInfo("status", List.of("String"), false);
        var result = DistinctValueCounter.applyCount(property, 1000, 1000);
        assertEquals(1000L, result.distinctValueCount());
        assertFalse(result.distinctValueCountCapped());
    }

    @Test
    void countOverCapIsReportedAsCappedAtTheCapValue() {
        // The dedupe-then-limit query returns cap+1 once it has seen more than cap distinct values.
        var property = new PropertyInfo("status", List.of("String"), false);
        var result = DistinctValueCounter.applyCount(property, 1001, 1000);
        assertEquals(1000L, result.distinctValueCount());
        assertTrue(result.distinctValueCountCapped());
    }

    // ---- count -------------------------------------------------------------

    @Test
    void countReturnsArrayTypedPropertyUnchangedWithoutQuerying() {
        // Passing a null Session proves the array-type shortcut never touches the database.
        var property = new PropertyInfo("tags", List.of("StringArray"), true);
        var result = new DistinctValueCounter(true, 1000).count(null, "Label", property);
        assertSame(property, result);
    }

    @Test
    void countIsNoopWhenDisabledWithoutQuerying() {
        // Passing a null Session proves the disabled shortcut never touches the database.
        var property = new PropertyInfo("status", List.of("String"), false);
        var result = new DistinctValueCounter(false, 1000).count(null, "Label", property);
        assertSame(property, result);
    }
}
