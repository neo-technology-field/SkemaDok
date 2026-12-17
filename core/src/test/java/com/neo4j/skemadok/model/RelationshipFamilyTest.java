package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Covers the membership and grouped-name rules for a parameterised relationship family.
 */
class RelationshipFamilyTest {

    @Test
    void membersAreCopiedAndKeepTheirOrder() {
        var input = new ArrayList<>(List.of("REL_B", "REL_A"));

        var family = new RelationshipFamily("REL", input);
        input.add("REL_C");

        assertEquals(List.of("REL_B", "REL_A"), family.members());
    }

    @Test
    void membersAreUnmodifiable() {
        var family = new RelationshipFamily("REL", List.of("REL_A"));

        assertThrows(UnsupportedOperationException.class, () -> family.members().add("REL_B"));
    }

    @Test
    void groupedTypeNameAddsTrailingUnderscore() {
        var family = new RelationshipFamily("COMP_HAS_COSTS_FOR_PROD",
                List.of("COMP_HAS_COSTS_FOR_PROD_1"));

        assertEquals("COMP_HAS_COSTS_FOR_PROD", family.base());
        assertEquals("COMP_HAS_COSTS_FOR_PROD_", family.groupedTypeName());
    }
}
