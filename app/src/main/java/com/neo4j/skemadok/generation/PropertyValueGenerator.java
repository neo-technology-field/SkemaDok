package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.Property;

/**
 * Strategy for inventing a value for a single property occurrence during seeding.
 *
 * <p>v1 ships a single placeholder implementation. A Faker-backed variant is intended
 * to drop in behind this interface once name-heuristic value generation is needed.
 */
public interface PropertyValueGenerator {

    /**
     * @param entityName the label or relationship type that carries the property
     * @param property the property definition
     * @param index zero-based ordinal of the entity within its label index space
     * @param mode how the value varies to satisfy the entity constraints
     * @return a value for the Neo4j driver type mapping, or {@code null} to leave it unset
     */
    Object generate(String entityName, Property property, long index, GenerationMode mode);
}
