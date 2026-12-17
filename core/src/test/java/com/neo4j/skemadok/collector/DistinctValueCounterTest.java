package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.ConstraintStatistics;
import com.neo4j.skemadok.model.ConstraintType;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.EntityKind;
import com.neo4j.skemadok.model.EntityTarget;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the distinct-value-count helper logic. No Neo4j connection required -
 * query paths are covered by SchemaCollectorIT. The tests here pass a {@code null}
 * Session to prove the no-query shortcuts never touch the database.
 */
class DistinctValueCounterTest {

    private static Constraints uniquenessOn(String label, String property) {
        return Constraints.of(List.of(new ConstraintDefinition(
                "c1", "UNIQUENESS", new EntityTarget(EntityKind.NODE, List.of(label)),
                List.of(property), new ConstraintStatistics(null))));
    }

    private static Property property(String name, boolean nullable, String... types) {
        return new Property(name,
                new PropertyStatistics(List.of(types), nullable, DistinctCount.unknown()),
                new Annotations("", ""));
    }

    // isArrayType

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

    // applyCount

    @Test
    void countUnderCapIsExactAndNotCapped() {
        var result = DistinctValueCounter.applyCount(property("status", false, "String"), 3, 1000);

        assertEquals(DistinctCount.exact(3), result.statistics().distinctCount());
    }

    @Test
    void countAtCapIsExactAndNotCapped() {
        var result = DistinctValueCounter.applyCount(property("status", false, "String"), 1000, 1000);

        assertEquals(1000L, result.statistics().distinctCount().count());
        assertEquals(DistinctCount.Kind.EXACT, result.statistics().distinctCount().kind());
    }

    @Test
    void countOverCapIsReportedAsALowerBoundAtTheCapValue() {
        // The dedupe-then-limit query returns cap+1 once it has seen more than cap distinct values.
        var result = DistinctValueCounter.applyCount(property("status", false, "String"), 1001, 1000);

        assertEquals(DistinctCount.lowerBound(1000), result.statistics().distinctCount());
    }

    // applyExactCount

    @Test
    void exactCountIsReportedAsIsEvenAboveTheCap() {
        // Constraint-derived counts are exact by construction — the cap bounds query cost, not the reported value.
        var result = DistinctValueCounter.applyExactCount(
                property("status", false, "String"), 5000L);

        assertEquals(DistinctCount.exact(5000), result.statistics().distinctCount());
    }

    // count

    @Test
    void countReturnsArrayTypedPropertyUnchangedWithoutQuerying() {
        var property = property("tags", true, "StringArray");
        var result = new DistinctValueCounter(true, 1000, uniquenessOn("Label", "tags"))
                .count(null, "Label", property);
        assertSame(property, result);
    }

    @Test
    void countIsNoopWhenDisabledWithoutQuerying() {
        var property = property("status", false, "String");
        var result = new DistinctValueCounter(false, 1000, uniquenessOn("Label", "status"))
                .count(null, "Label", property);
        assertSame(property, result);
    }

    @Test
    void disabledFlagWinsOverUniquenessConstraint() {
        // Even a constraint-protected property stays unset when counting is disabled — the flag turns the feature off, it does not switch it to a cheaper mode.
        var property = property("status", false, "String");
        var result = new DistinctValueCounter(false, 1000, uniquenessOn("Label", "status"))
                .count(null, "Label", property);
        assertSame(property, result);
        assertEquals(DistinctCount.unknown(), result.statistics().distinctCount());
    }

    @Test
    void arrayExclusionWinsOverUniquenessConstraint() {
        var property = property("tags", true, "StringArray");
        var result = new DistinctValueCounter(true, 1000, uniquenessOn("Label", "tags"))
                .count(null, "Label", property);
        assertSame(property, result);
        assertEquals(DistinctCount.unknown(), result.statistics().distinctCount());
    }

    // shortcut lookup

    @Test
    void shortcutLookupReturnsConstraintForConstrainedProperty() {
        var counter = new DistinctValueCounter(true, 1000, uniquenessOn("Person", "email"));
        var constraint = counter.shortcut("Person", property("email", false, "String")).orElseThrow();

        assertEquals(ConstraintType.NODE_PROPERTY_UNIQUENESS, constraint.kind().orElseThrow());
        assertFalse(constraint.guaranteesExistence());
    }

    @Test
    void shortcutLookupIsEmptyForUnconstrainedProperty() {
        var counter = new DistinctValueCounter(true, 1000, uniquenessOn("Person", "email"));

        assertTrue(counter.shortcut("Person", property("name", false, "String")).isEmpty());
    }

    @Test
    void shortcutLookupIsEmptyForCompositeMembers() {
        var uniqueness = Constraints.of(List.of(new ConstraintDefinition(
                "c1", "UNIQUENESS", new EntityTarget(EntityKind.NODE, List.of("Listing")),
                List.of("src", "ext"), new ConstraintStatistics(null))));
        var counter = new DistinctValueCounter(true, 1000, uniqueness);

        assertTrue(counter.shortcut("Listing", property("src", false, "String")).isEmpty());
    }
}
