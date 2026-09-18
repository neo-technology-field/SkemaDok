package com.neo4j.skemadok.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Guards the backward-compatibility contract for {@link PropertyInfo}'s distinct-value-count
 * fields. Old {@code schema.json} files predate these fields, so Jackson must default a missing
 * {@code distinctValueCount} to {@code null} and a missing {@code distinctValueCountCapped} to
 * {@code false} rather than failing the read.
 */
class PropertyInfoJsonTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void distinctValueCountRoundTripsThroughJson() throws Exception {
        var original = new PropertyInfo("status", List.of("String"), false)
                .withDistinctValueCount(42, true);

        var json = objectMapper.writeValueAsString(original);
        var readBack = objectMapper.readValue(json, PropertyInfo.class);

        assertEquals(Long.valueOf(42), readBack.distinctValueCount());
        assertTrue(readBack.distinctValueCountCapped());
    }

    @Test
    void missingDistinctValueFieldsDefaultGracefully() throws Exception {
        var oldJson = """
                {
                    "name": "status",
                    "types": ["String"],
                    "nullable": false,
                    "description": "",
                    "dataSource": ""
                }
                """;

        var readBack = objectMapper.readValue(oldJson, PropertyInfo.class);

        assertEquals("status", readBack.name());
        assertNull(readBack.distinctValueCount());
        assertFalse(readBack.distinctValueCountCapped());
    }
}
