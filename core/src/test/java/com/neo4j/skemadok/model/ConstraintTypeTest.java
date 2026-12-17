package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for parsing constraint-type strings in any dialect Neo4j has used across
 * server versions.
 */
class ConstraintTypeTest {

    // modern (Cypher 25) spellings

    @Test
    void modernNodePropertyUniquenessIsParsed() {
        assertEquals(ConstraintType.NODE_PROPERTY_UNIQUENESS,
                ConstraintType.parse("NODE_PROPERTY_UNIQUENESS").orElseThrow());
    }

    @Test
    void modernRelationshipPropertyUniquenessIsParsed() {
        assertEquals(ConstraintType.RELATIONSHIP_PROPERTY_UNIQUENESS,
                ConstraintType.parse("RELATIONSHIP_PROPERTY_UNIQUENESS").orElseThrow());
    }

    @Test
    void modernNodeKeyIsParsed() {
        assertEquals(ConstraintType.NODE_KEY, ConstraintType.parse("NODE_KEY").orElseThrow());
    }

    @Test
    void modernRelationshipKeyIsParsed() {
        assertEquals(ConstraintType.RELATIONSHIP_KEY, ConstraintType.parse("RELATIONSHIP_KEY").orElseThrow());
    }

    @Test
    void modernExistenceAndTypeKindsAreParsed() {
        assertEquals(ConstraintType.NODE_PROPERTY_EXISTENCE,
                ConstraintType.parse("NODE_PROPERTY_EXISTENCE").orElseThrow());
        assertEquals(ConstraintType.RELATIONSHIP_PROPERTY_EXISTENCE,
                ConstraintType.parse("RELATIONSHIP_PROPERTY_EXISTENCE").orElseThrow());
        assertEquals(ConstraintType.NODE_PROPERTY_TYPE,
                ConstraintType.parse("NODE_PROPERTY_TYPE").orElseThrow());
        assertEquals(ConstraintType.RELATIONSHIP_PROPERTY_TYPE,
                ConstraintType.parse("RELATIONSHIP_PROPERTY_TYPE").orElseThrow());
    }

    @Test
    void modernGraphTypeKindsAreParsed() {
        // 25.x graph types surface these constraint kinds; parsing them keeps the unknown-type warning quiet on modern servers even though nothing renders them.
        assertEquals(ConstraintType.NODE_LABEL_EXISTENCE,
                ConstraintType.parse("NODE_LABEL_EXISTENCE").orElseThrow());
        assertEquals(ConstraintType.RELATIONSHIP_SOURCE_LABEL,
                ConstraintType.parse("RELATIONSHIP_SOURCE_LABEL").orElseThrow());
        assertEquals(ConstraintType.RELATIONSHIP_TARGET_LABEL,
                ConstraintType.parse("RELATIONSHIP_TARGET_LABEL").orElseThrow());
    }

    // 4.x/5.x spellings and dead aliases

    @Test
    void legacyNodeUniquenessIsParsedAsNodePropertyUniqueness() {
        assertEquals(ConstraintType.NODE_PROPERTY_UNIQUENESS,
                ConstraintType.parse("UNIQUENESS").orElseThrow());
    }

    @Test
    void legacyRelationshipUniquenessIsParsedAsRelationshipPropertyUniqueness() {
        assertEquals(ConstraintType.RELATIONSHIP_PROPERTY_UNIQUENESS,
                ConstraintType.parse("RELATIONSHIP_UNIQUENESS").orElseThrow());
    }

    @Test
    void nodeUniquenessAliasIsParsed() {
        assertEquals(ConstraintType.NODE_PROPERTY_UNIQUENESS,
                ConstraintType.parse("NODE_UNIQUENESS").orElseThrow());
    }

    @Test
    void relUniquenessAliasIsParsed() {
        assertEquals(ConstraintType.RELATIONSHIP_PROPERTY_UNIQUENESS,
                ConstraintType.parse("REL_UNIQUENESS").orElseThrow());
    }

    @Test
    void relKeyAliasIsParsed() {
        assertEquals(ConstraintType.RELATIONSHIP_KEY,
                ConstraintType.parse("REL_KEY").orElseThrow());
    }

    @Test
    void existenceAliasesAreParsed() {
        assertEquals(ConstraintType.NODE_PROPERTY_EXISTENCE,
                ConstraintType.parse("NODE_EXISTENCE").orElseThrow());
        assertEquals(ConstraintType.RELATIONSHIP_PROPERTY_EXISTENCE,
                ConstraintType.parse("REL_EXISTENCE").orElseThrow());
    }

    // case-insensitivity and empty input

    @Test
    void parsingIsCaseInsensitive() {
        assertEquals(ConstraintType.NODE_KEY, ConstraintType.parse("node_key").orElseThrow());
    }

    @Test
    void unrecognizedTypeIsEmpty() {
        assertTrue(ConstraintType.parse("SomethingUnknown").isEmpty());
    }

    @Test
    void nullAndBlankTypeIsEmpty() {
        assertTrue(ConstraintType.parse(null).isEmpty());
        assertTrue(ConstraintType.parse("").isEmpty());
        assertTrue(ConstraintType.parse("   ").isEmpty());
    }

    @Test
    void isRecognisedIsTrueInAnyDialect() {
        assertTrue(ConstraintType.isRecognised("UNIQUENESS"));
        assertTrue(ConstraintType.isRecognised("uniqueness"));
        assertTrue(ConstraintType.isRecognised("NODE_PROPERTY_UNIQUENESS"));
    }

    @Test
    void isRecognisedIsFalseForUnknownNullAndBlank() {
        assertFalse(ConstraintType.isRecognised("SomethingUnknown"));
        assertFalse(ConstraintType.isRecognised(null));
        assertFalse(ConstraintType.isRecognised(""));
    }

    // normalise

    @Test
    void normaliseMapsLegacySpellingToModernToken() {
        assertEquals("NODE_PROPERTY_UNIQUENESS", ConstraintType.normalise("UNIQUENESS"));
        assertEquals("RELATIONSHIP_PROPERTY_UNIQUENESS", ConstraintType.normalise("REL_UNIQUENESS"));
    }

    @Test
    void normalisePassesThroughAlreadyModernInput() {
        assertEquals("NODE_KEY", ConstraintType.normalise("NODE_KEY"));
    }

    @Test
    void normalisePassesThroughUnrecognizedInputUnchanged() {
        assertEquals("SomethingUnknown", ConstraintType.normalise("SomethingUnknown"));
    }

    @Test
    void normaliseOfNullIsNull() {
        assertNull(ConstraintType.normalise(null));
    }

    @Test
    void everyConstantNameRoundTripsThroughParse() {
        for (var kind : ConstraintType.values()) {
            assertEquals(kind, ConstraintType.parse(kind.name()).orElseThrow());
        }
    }
}
