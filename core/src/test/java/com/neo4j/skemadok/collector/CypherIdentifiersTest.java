package com.neo4j.skemadok.collector;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for Cypher identifier escaping. No Neo4j connection required.
 */
class CypherIdentifiersTest {

    @Test
    void plainIdentifierIsReturnedUnchanged() {
        assertEquals("Person", CypherIdentifiers.escape("Person"));
    }

    @Test
    void singleBacktickIsDoubled() {
        assertEquals("Foo``Bar", CypherIdentifiers.escape("Foo`Bar"));
    }

    @Test
    void multipleBackticksAreAllDoubled() {
        assertEquals("``A````B``", CypherIdentifiers.escape("`A``B`"));
    }

    @Test
    void emptyStringReturnsEmptyString() {
        assertEquals("", CypherIdentifiers.escape(""));
    }
}
