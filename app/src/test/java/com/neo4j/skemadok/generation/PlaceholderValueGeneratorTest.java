package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.Property;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.neo4j.skemadok.testing.CurrentModelFixtures.exactProperty;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.lowerBoundProperty;
import static com.neo4j.skemadok.testing.CurrentModelFixtures.property;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PlaceholderValueGeneratorTest {

    private final PlaceholderValueGenerator generator = new PlaceholderValueGenerator();

    // non-unique (constant placeholders)

    @Test
    void primitiveTypesMapToTypeAppropriateValues() {
        assertEquals("value_0", generator.generate("X", property("name", "String", false), 0, GenerationMode.NONE));
        assertEquals(0L, generator.generate("X", property("age", "Long", false), 0, GenerationMode.NONE));
        assertEquals(0L, generator.generate("X", property("age", "Integer", false), 0, GenerationMode.NONE));
        assertEquals(0.0d, generator.generate("X", property("ratio", "Double", false), 0, GenerationMode.NONE));
        assertEquals(Boolean.FALSE, generator.generate("X", property("active", "Boolean", false), 0, GenerationMode.NONE));
    }

    @Test
    void temporalTypesProduceJavaTimeValues() {
        assertEquals(LocalDate.of(2024, 1, 1),
                generator.generate("X", property("dob", "Date", false), 0, GenerationMode.NONE));
        assertEquals(ZonedDateTime.parse("2026-05-17T00:00:00Z"),
                generator.generate("X", property("ts", "DateTime", false), 0, GenerationMode.NONE));
        assertEquals(LocalDateTime.of(2024, 1, 1, 0, 0),
                generator.generate("X", property("ts", "LocalDateTime", false), 0, GenerationMode.NONE));
    }

    @Test
    void unsupportedSpatialTypesReturnNullSoTheyAreSkipped() {
        assertNull(generator.generate("X", property("location", "Point", true), 0, GenerationMode.NONE));
        assertNull(generator.generate("X", property("dur", "Duration", true), 0, GenerationMode.NONE));
    }

    @Test
    void firstTypeWinsForDriftedSchemas() {
        var drifted = property("amount", List.of("Long", "String"), false, DistinctCount.unknown());
        assertEquals(0L, generator.generate("X", drifted, 0, GenerationMode.NONE));
    }

    @Test
    void missingTypeListFallsBackToString() {
        var noType = property("blob", List.of(), false, DistinctCount.unknown());
        assertEquals("value_0", generator.generate("X", noType, 0, GenerationMode.NONE));
    }

    // unique (vary by index)

    @Test
    void uniqueStringIsJustTheIndexAsText() {
        var type = property("id", "String", false);
        assertEquals("0", generator.generate("Person", type, 0, GenerationMode.UNIQUE));
        assertEquals("42", generator.generate("Person", type, 42, GenerationMode.UNIQUE));
        assertEquals("42", generator.generate("Company", type, 42, GenerationMode.UNIQUE));
    }

    @Test
    void uniqueNumericTypesAreTheIndexCoerced() {
        var longType = property("n", "Long", false);
        assertEquals(0L, generator.generate("X", longType, 0, GenerationMode.UNIQUE));
        assertEquals(42L, generator.generate("X", longType, 42, GenerationMode.UNIQUE));

        var doubleType = property("d", "Double", false);
        assertEquals(0.0d, generator.generate("X", doubleType, 0, GenerationMode.UNIQUE));
        assertEquals(42.0d, generator.generate("X", doubleType, 42, GenerationMode.UNIQUE));
    }

    @Test
    void uniqueDateMovesByEpochDayPerIndex() {
        var type = property("d", "Date", false);
        assertEquals(LocalDate.of(2024, 1, 1), generator.generate("X", type, 0, GenerationMode.UNIQUE));
        assertEquals(LocalDate.of(2024, 1, 2), generator.generate("X", type, 1, GenerationMode.UNIQUE));
        assertEquals(LocalDate.of(2024, 1, 1).plusDays(100),
                generator.generate("X", type, 100, GenerationMode.UNIQUE));
    }

    @Test
    void uniqueDateTimeAdvancesBySecondsPerIndex() {
        var type = property("ts", "DateTime", false);
        var base = ZonedDateTime.parse("2026-05-17T00:00:00Z");
        assertEquals(base, generator.generate("X", type, 0, GenerationMode.UNIQUE));
        assertEquals(base.plusSeconds(1), generator.generate("X", type, 1, GenerationMode.UNIQUE));
        assertEquals(base.plusSeconds(500), generator.generate("X", type, 500, GenerationMode.UNIQUE));
    }

    @Test
    void uniqueStringArrayWrapsTheIndexString() {
        var type = property("tags", "StringArray", false);
        assertEquals(List.of("0"), generator.generate("X", type, 0, GenerationMode.UNIQUE));
        assertEquals(List.of("99"), generator.generate("X", type, 99, GenerationMode.UNIQUE));
    }

    @Test
    void uniqueLongArrayWrapsTheIndex() {
        var type = property("codes", "LongArray", false);
        assertEquals(List.of(0L), generator.generate("X", type, 0, GenerationMode.UNIQUE));
        assertEquals(List.of(7L), generator.generate("X", type, 7, GenerationMode.UNIQUE));
    }

    @Test
    void uniqueBooleanFallsBackWithWarning() {
        var type = property("flag", "Boolean", false);
        assertEquals(Boolean.FALSE, generator.generate("X", type, 0, GenerationMode.UNIQUE));
        assertEquals(Boolean.FALSE, generator.generate("X", type, 5, GenerationMode.UNIQUE));
    }

    @Test
    void uniquePointAndDurationReturnNull() {
        assertNull(generator.generate("X", property("loc", "Point", false), 0, GenerationMode.UNIQUE));
        assertNull(generator.generate("X", property("dur", "Duration", false), 0, GenerationMode.UNIQUE));
    }

    // distinct-value-count aware generation

    @Test
    void exactStringCountCyclesWithinTheCount() {
        var type = exactProperty("status", "String", false, 4);
        assertEquals("value_0", generator.generate("X", type, 0, GenerationMode.NONE));
        assertEquals("value_1", generator.generate("X", type, 1, GenerationMode.NONE));
        assertEquals("value_3", generator.generate("X", type, 3, GenerationMode.NONE));
        assertEquals("value_0", generator.generate("X", type, 4, GenerationMode.NONE));
        assertEquals("value_2", generator.generate("X", type, 10, GenerationMode.NONE));
    }

    @Test
    void exactLongCountCyclesWithinTheCount() {
        var type = exactProperty("rank", "Long", false, 3);
        assertEquals(0L, generator.generate("X", type, 0, GenerationMode.NONE));
        assertEquals(2L, generator.generate("X", type, 2, GenerationMode.NONE));
        assertEquals(0L, generator.generate("X", type, 3, GenerationMode.NONE));
    }

    @Test
    void lowerBoundCountProducesOneValuePerNode() {
        var type = lowerBoundProperty("name", "String", false, 1000);
        assertEquals("value_0", generator.generate("X", type, 0, GenerationMode.NONE));
        assertEquals("value_42", generator.generate("X", type, 42, GenerationMode.NONE));
    }

    @Test
    void absentCountProducesOneValuePerNode() {
        assertEquals("value_7", generator.generate("X", property("status", "String", false), 7,
                GenerationMode.NONE));
        assertEquals(42L, generator.generate("X", property("rank", "Long", false), 42,
                GenerationMode.NONE));
    }

    @Test
    void exactZeroCountProducesOneValuePerNodeWithoutDeletingTheProperty() {
        var type = property("status", List.of("String"), false, DistinctCount.exact(0));
        assertEquals("value_7", generator.generate("X", type, 7, GenerationMode.NONE));
    }

    @Test
    void booleanCountOneIsAlwaysFalse() {
        var type = exactProperty("flag", "Boolean", false, 1);
        assertEquals(Boolean.FALSE, generator.generate("X", type, 0, GenerationMode.NONE));
        assertEquals(Boolean.FALSE, generator.generate("X", type, 5, GenerationMode.NONE));
    }

    @Test
    void booleanCountTwoAlternates() {
        var type = exactProperty("flag", "Boolean", false, 2);
        assertEquals(Boolean.FALSE, generator.generate("X", type, 0, GenerationMode.NONE));
        assertEquals(Boolean.TRUE, generator.generate("X", type, 1, GenerationMode.NONE));
        assertEquals(Boolean.FALSE, generator.generate("X", type, 2, GenerationMode.NONE));
    }

    // composite-group member generation

    @Test
    void compositeMembersTakeTheirSlotsFromTheLeadingCycle() {
        var src = exactProperty("src", "String", false, 2);
        var ext = exactProperty("ext", "String", false, 3);
        var srcCycle = CompositeValueCycle.member(3, 2, 3);
        var extCycle = CompositeValueCycle.leading(3);
        var expectedSrc = List.of("value_0", "value_1", "value_0", "value_1", "value_0", "value_1");
        var expectedExt = List.of("value_0", "value_1", "value_2", "value_0", "value_1", "value_2");
        var tuples = new HashSet<>();
        for (long i = 0; i < 6; i++) {
            var srcValue = generator.generate("L", src, i, GenerationMode.compositeMember(srcCycle));
            var extValue = generator.generate("L", ext, i, GenerationMode.compositeMember(extCycle));
            assertEquals(expectedSrc.get((int) i), srcValue);
            assertEquals(expectedExt.get((int) i), extValue);
            tuples.add(srcValue + "|" + extValue);
        }
        assertEquals(6, tuples.size(), "all six tuples must be distinct");
    }

    @Test
    void compositeMemberPastItsProductRepeatsTuplesSoPlansMustNotSelectIt() {
        var src = exactProperty("src", "String", false, 2);
        var ext = exactProperty("ext", "String", false, 3);
        var srcCycle = CompositeValueCycle.member(3, 2, 3);
        var extCycle = CompositeValueCycle.leading(3);
        var at = generator.generate("L", src, 0, GenerationMode.compositeMember(srcCycle))
                + (String) generator.generate("L", ext, 0, GenerationMode.compositeMember(extCycle));
        var repeat = generator.generate("L", src, 6, GenerationMode.compositeMember(srcCycle))
                + (String) generator.generate("L", ext, 6, GenerationMode.compositeMember(extCycle));
        assertEquals(at, repeat);
    }

    @Test
    void compositeMemberWithoutExactCountFallsBackToPerIndexUniqueness() {
        var lowerBound = lowerBoundProperty("src", "String", false, 1000);
        var cycle = GenerationMode.compositeMember(CompositeValueCycle.leading(2));
        assertEquals("5", generator.generate("L", lowerBound, 5, cycle));

        var absent = property("src", "String", false);
        assertEquals("5", generator.generate("L", absent, 5, cycle));
    }

    @Test
    void compositeLongMemberCyclesItsOrdinal() {
        var type = exactProperty("code", "Long", false, 3);
        var mode = GenerationMode.compositeMember(CompositeValueCycle.leading(3));
        assertEquals(0L, generator.generate("L", type, 0, mode));
        assertEquals(0L, generator.generate("L", type, 3, mode));
        assertEquals(1L, generator.generate("L", type, 4, mode));
        assertEquals(2L, generator.generate("L", type, 11, mode));
    }

    @Test
    void compositeFollowerShiftsWithinItsOwnCount() {
        var type = exactProperty("code", "Long", false, 3);
        var mode = GenerationMode.compositeMember(CompositeValueCycle.member(4, 3, 4));
        assertEquals(0L, generator.generate("L", type, 0, mode));
        assertEquals(1L, generator.generate("L", type, 4, mode));
        assertEquals(2L, generator.generate("L", type, 5, mode));
        assertEquals(1L, generator.generate("L", type, 7, mode));
    }

    @Test
    void compositeBooleanMemberCollapsesToTwoValues() {
        var type = exactProperty("flag", "Boolean", false, 4);
        var mode = GenerationMode.compositeMember(CompositeValueCycle.leading(4));
        var values = new HashSet<>();
        for (long i = 0; i < 8; i++) {
            values.add(generator.generate("L", type, i, mode));
        }
        assertEquals(Set.of(Boolean.FALSE, Boolean.TRUE), values);
    }
}
