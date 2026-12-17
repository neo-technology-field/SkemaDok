package com.neo4j.skemadok.collector;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for parsing the dbms.components() version string. No Neo4j connection
 * required.
 */
class ServerVersionTest {

    // parsing

    @Test
    void parsesOldNumberingScheme() {
        var version = ServerVersion.parse("5.26.4").orElseThrow();
        assertEquals(5, version.major());
        assertEquals(26, version.minor());
        assertEquals(4, version.patch());
    }

    @Test
    void parsesCalendarNumberingScheme() {
        var version = ServerVersion.parse("2025.09.0").orElseThrow();
        assertEquals(2025, version.major());
        assertEquals(9, version.minor());
        assertEquals(0, version.patch());
    }

    @Test
    void parsesFourXVersions() {
        assertEquals(4, ServerVersion.parse("4.4.11").orElseThrow().major());
    }

    @Test
    void toleratesVendorSuffixes() {
        var version = ServerVersion.parse("5.26.4+ea").orElseThrow();
        assertEquals(4, version.patch());
    }

    @Test
    void nullAndBlankAreEmpty() {
        assertTrue(ServerVersion.parse(null).isEmpty());
        assertTrue(ServerVersion.parse("").isEmpty());
        assertTrue(ServerVersion.parse("   ").isEmpty());
    }

    @Test
    void unknownAndTwoPartStringsAreEmpty() {
        // dbms.components() reports "unknown" on privilege errors; two-part strings have never been reported — both are treated as unreadable rather than guessed at.
        assertTrue(ServerVersion.parse("unknown").isEmpty());
        assertTrue(ServerVersion.parse("5.26").isEmpty());
    }

    // comparison

    @Test
    void versionsCompareAcrossSchemes() {
        // Calendar-scheme versions (2025+) compare greater than any old-scheme version (5.x and below) without needing scheme detection.
        assertTrue(ServerVersion.parse("5.26.4").orElseThrow()
                .compareTo(ServerVersion.parse("2025.01.0").orElseThrow()) < 0);
        assertTrue(ServerVersion.parse("4.4.11").orElseThrow()
                .compareTo(ServerVersion.parse("5.0.0").orElseThrow()) < 0);
    }

    @Test
    void versionsCompareWithinScheme() {
        var v5264 = ServerVersion.parse("5.26.4").orElseThrow();
        var v5265 = ServerVersion.parse("5.26.5").orElseThrow();
        var v60 = ServerVersion.parse("6.0.0").orElseThrow();
        assertTrue(v5264.compareTo(v5265) < 0);
        assertTrue(v5265.compareTo(v60) < 0);
        assertEquals(0, v5264.compareTo(ServerVersion.parse("5.26.4").orElseThrow()));
    }

    // formatting

    @Test
    void toStringEchoesTheServerSpellingVerbatim() {
        assertEquals("5.26.4", ServerVersion.parse("5.26.4").orElseThrow().toString());
        assertEquals("5.26.4+ea", ServerVersion.parse("5.26.4+ea").orElseThrow().toString());
        // Calendar versions are zero-padded — the report must not re-format them.
        assertEquals("2025.09.0", ServerVersion.parse("2025.09.0").orElseThrow().toString());
    }
}
