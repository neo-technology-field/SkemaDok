package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for parsing Cypher type-name strings in either dialect Neo4j has used across
 * server versions.
 */
class PropertyTypeTest {

    // ---- modern scalar spellings --------------------------------------------

    @Test
    void modernStringIsParsed() {
        var parsed = PropertyType.parse("STRING NOT NULL").orElseThrow();
        assertEquals(PropertyType.STRING, parsed.base());
        assertFalse(parsed.array());
    }

    @Test
    void modernIntegerIsParsedAsLong() {
        var parsed = PropertyType.parse("INTEGER NOT NULL").orElseThrow();
        assertEquals(PropertyType.LONG, parsed.base());
        assertFalse(parsed.array());
    }

    @Test
    void modernFloatIsParsedAsDouble() {
        var parsed = PropertyType.parse("FLOAT NOT NULL").orElseThrow();
        assertEquals(PropertyType.DOUBLE, parsed.base());
        assertFalse(parsed.array());
    }

    @Test
    void modernBooleanIsParsed() {
        assertEquals(PropertyType.BOOLEAN, PropertyType.parse("BOOLEAN NOT NULL").orElseThrow().base());
    }

    @Test
    void modernDateIsParsed() {
        assertEquals(PropertyType.DATE, PropertyType.parse("DATE NOT NULL").orElseThrow().base());
    }

    @Test
    void modernZonedDatetimeIsParsedAsDateTime() {
        assertEquals(PropertyType.DATE_TIME, PropertyType.parse("ZONED DATETIME NOT NULL").orElseThrow().base());
    }

    @Test
    void modernLocalDatetimeIsParsed() {
        assertEquals(PropertyType.LOCAL_DATE_TIME, PropertyType.parse("LOCAL DATETIME NOT NULL").orElseThrow().base());
    }

    @Test
    void modernZonedTimeIsParsedAsTime() {
        assertEquals(PropertyType.TIME, PropertyType.parse("ZONED TIME NOT NULL").orElseThrow().base());
    }

    @Test
    void modernLocalTimeIsParsed() {
        assertEquals(PropertyType.LOCAL_TIME, PropertyType.parse("LOCAL TIME NOT NULL").orElseThrow().base());
    }

    @Test
    void modernDurationIsParsed() {
        assertEquals(PropertyType.DURATION, PropertyType.parse("DURATION NOT NULL").orElseThrow().base());
    }

    @Test
    void modernPointIsParsed() {
        assertEquals(PropertyType.POINT, PropertyType.parse("POINT NOT NULL").orElseThrow().base());
    }

    // ---- modern list spellings ------------------------------------------------

    @Test
    void modernListOfStringIsParsedAsStringArray() {
        var parsed = PropertyType.parse("LIST<STRING NOT NULL> NOT NULL").orElseThrow();
        assertEquals(PropertyType.STRING, parsed.base());
        assertTrue(parsed.array());
        assertEquals("StringArray", parsed.legacyName());
    }

    @Test
    void modernListOfIntegerIsParsedAsLongArray() {
        var parsed = PropertyType.parse("LIST<INTEGER NOT NULL> NOT NULL").orElseThrow();
        assertEquals(PropertyType.LONG, parsed.base());
        assertTrue(parsed.array());
        assertEquals("LongArray", parsed.legacyName());
    }

    @Test
    void modernListOfFloatIsParsedAsDoubleArray() {
        var parsed = PropertyType.parse("LIST<FLOAT NOT NULL> NOT NULL").orElseThrow();
        assertEquals(PropertyType.DOUBLE, parsed.base());
        assertTrue(parsed.array());
        assertEquals("DoubleArray", parsed.legacyName());
    }

    @Test
    void modernListOfBooleanIsParsedAsBooleanArray() {
        var parsed = PropertyType.parse("LIST<BOOLEAN NOT NULL> NOT NULL").orElseThrow();
        assertEquals(PropertyType.BOOLEAN, parsed.base());
        assertTrue(parsed.array());
    }

    // ---- legacy scalar spellings, including dead aliases -----------------------

    @Test
    void legacyStringIsParsed() {
        assertEquals(PropertyType.STRING, PropertyType.parse("String").orElseThrow().base());
    }

    @Test
    void legacyLongIsParsed() {
        assertEquals(PropertyType.LONG, PropertyType.parse("Long").orElseThrow().base());
    }

    @Test
    void legacyIntegerAliasIsParsedAsLong() {
        assertEquals(PropertyType.LONG, PropertyType.parse("Integer").orElseThrow().base());
    }

    @Test
    void legacyIntAliasIsParsedAsLong() {
        assertEquals(PropertyType.LONG, PropertyType.parse("Int").orElseThrow().base());
    }

    @Test
    void legacyDoubleIsParsed() {
        assertEquals(PropertyType.DOUBLE, PropertyType.parse("Double").orElseThrow().base());
    }

    @Test
    void legacyFloatAliasIsParsedAsDouble() {
        assertEquals(PropertyType.DOUBLE, PropertyType.parse("Float").orElseThrow().base());
    }

    @Test
    void legacyDateTimeIsParsed() {
        assertEquals(PropertyType.DATE_TIME, PropertyType.parse("DateTime").orElseThrow().base());
    }

    @Test
    void legacyZonedDateTimeAliasIsParsedAsDateTime() {
        assertEquals(PropertyType.DATE_TIME, PropertyType.parse("ZonedDateTime").orElseThrow().base());
    }

    // ---- legacy array spellings -------------------------------------------------

    @Test
    void legacyStringArrayIsParsed() {
        var parsed = PropertyType.parse("StringArray").orElseThrow();
        assertEquals(PropertyType.STRING, parsed.base());
        assertTrue(parsed.array());
    }

    @Test
    void legacyBooleanArrayIsParsed() {
        var parsed = PropertyType.parse("BooleanArray").orElseThrow();
        assertEquals(PropertyType.BOOLEAN, parsed.base());
        assertTrue(parsed.array());
    }

    // ---- unrecognized input -----------------------------------------------------

    @Test
    void unrecognizedTypeIsEmpty() {
        assertTrue(PropertyType.parse("SomethingUnknown").isEmpty());
    }

    // ---- legacyName() round-trips to the canonical spelling ---------------------

    @Test
    void legacyNameRoundTripsAliasesToCanonicalSpelling() {
        assertEquals("Long", PropertyType.parse("Integer").orElseThrow().legacyName());
        assertEquals("Long", PropertyType.parse("Int").orElseThrow().legacyName());
        assertEquals("Double", PropertyType.parse("Float").orElseThrow().legacyName());
        assertEquals("DateTime", PropertyType.parse("ZonedDateTime").orElseThrow().legacyName());
    }

    // ---- legacyNameOf ------------------------------------------------------------

    @Test
    void legacyNameOfNormalizesModernInput() {
        assertEquals("String", PropertyType.legacyNameOf("STRING NOT NULL"));
    }

    @Test
    void legacyNameOfPassesThroughAlreadyLegacyInput() {
        assertEquals("Long", PropertyType.legacyNameOf("Long"));
    }

    @Test
    void legacyNameOfNormalizesArrayInput() {
        assertEquals("StringArray", PropertyType.legacyNameOf("LIST<STRING NOT NULL> NOT NULL"));
    }

    @Test
    void legacyNameOfPassesThroughUnrecognizedInputUnchanged() {
        assertEquals("SomethingUnknown", PropertyType.legacyNameOf("SomethingUnknown"));
    }

    // ---- isArray -------------------------------------------------------------

    @Test
    void isArrayIsTrueForModernListInput() {
        assertTrue(PropertyType.isArray("LIST<STRING NOT NULL> NOT NULL"));
    }

    @Test
    void isArrayIsTrueForLegacyArrayInput() {
        assertTrue(PropertyType.isArray("StringArray"));
    }

    @Test
    void isArrayIsFalseForScalarInput() {
        assertFalse(PropertyType.isArray("String"));
    }

    @Test
    void isArrayIsFalseForUnrecognizedInput() {
        assertFalse(PropertyType.isArray("SomethingUnknown"));
    }

    // ---- scalarOf --------------------------------------------------------------

    @Test
    void scalarOfReturnsBaseForModernScalarInput() {
        assertEquals(PropertyType.LONG, PropertyType.scalarOf("INTEGER NOT NULL").orElseThrow());
    }

    @Test
    void scalarOfReturnsBaseForLegacyScalarInput() {
        assertEquals(PropertyType.LONG, PropertyType.scalarOf("Long").orElseThrow());
    }

    @Test
    void scalarOfIsEmptyForArrayInput() {
        assertTrue(PropertyType.scalarOf("StringArray").isEmpty());
    }

    @Test
    void scalarOfIsEmptyForUnrecognizedInput() {
        assertTrue(PropertyType.scalarOf("SomethingUnknown").isEmpty());
    }

    // ---- legacyNamesOf -----------------------------------------------------------

    @Test
    void legacyNamesOfMapsEachElement() {
        var result = PropertyType.legacyNamesOf(List.of("INTEGER NOT NULL", "STRING NOT NULL"));
        assertEquals(List.of("Long", "String"), result);
    }

    @Test
    void legacyNamesOfSortsTheResult() {
        var result = PropertyType.legacyNamesOf(List.of("STRING NOT NULL", "BOOLEAN NOT NULL"));
        assertEquals(List.of("Boolean", "String"), result);
    }

    @Test
    void legacyNamesOfPassesThroughUnrecognizedElementsUnchanged() {
        var result = PropertyType.legacyNamesOf(List.of("SomethingUnknown", "Long"));
        assertEquals(List.of("Long", "SomethingUnknown"), result);
    }

    @Test
    void legacyNamesOfOnEmptyCollectionIsEmpty() {
        assertTrue(PropertyType.legacyNamesOf(List.of()).isEmpty());
    }
}
