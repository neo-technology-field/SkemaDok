package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.model.PropertyInfo;
import com.neo4j.skemadok.model.PropertyType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.*;
import java.util.List;

/**
 * Type-aware value generation for seeded nodes and relationships.
 *
 * <p>For properties that participate in a UNIQUENESS or KEY constraint the generator varies the
 * returned value by {@code index} so the seeded batch can satisfy the constraint without
 * collisions. Boolean and spatial / duration types are not unique-able and are flagged with a
 * warning — the downstream constraint creation will then fail loudly and informatively rather
 * than silently producing duplicates.
 *
 * <p>For other properties the generator reproduces cardinality when a distinct-value count was
 * collected: an exact count cycles the generated values within that count, while a capped count
 * or no count produces one value per node.
 */
public class PlaceholderValueGenerator implements PropertyValueGenerator {

    private static final Logger log = LoggerFactory.getLogger(PlaceholderValueGenerator.class);

    private static final LocalDate DATE_BASE = LocalDate.of(2024, 1, 1);
    private static final ZonedDateTime ZONED_BASE = ZonedDateTime.parse("2026-05-17T00:00:00Z");
    private static final LocalDateTime LOCAL_BASE = LocalDateTime.of(2024, 1, 1, 0, 0);
    private static final OffsetTime OFFSET_TIME_BASE = OffsetTime.parse("00:00:00Z");
    private static final LocalTime LOCAL_TIME_BASE = LocalTime.of(0, 0);

    /**
     * Produces a type-appropriate value from an ordinal, used to reproduce a property's
     * cardinality: the exact case cycles within the count, while the no-signal and capped cases
     * receive one value per entity. Array-typed values are wrapped in a list.
     */
    private static Object generateByOrdinal(String type, long ordinal) {
        var parsed = PropertyType.parse(type);
        if (parsed.isEmpty()) {
            return "value_" + ordinal;
        }
        return wrapIfArray(parsed.get(), scalarValue(parsed.get().base(), ordinal, "value_"));
    }

    /**
     * Produces a value that varies by {@code index} so a UNIQUENESS or KEY constraint can be
     * satisfied without collisions. Boolean and spatial / duration types cannot vary per index
     * and fall back with a warning — the downstream constraint creation then fails loudly and
     * informatively rather than silently producing duplicates.
     */
    private static Object generateUnique(String ownerName, PropertyInfo property, String type, long index) {
        var parsed = PropertyType.parse(type);
        if (parsed.isEmpty()) {
            return String.valueOf(index);
        }
        var scalar = switch (parsed.get().base()) {
            case BOOLEAN -> {
                log.warn("Property {}.{} is {}-typed and participates in a uniqueness constraint; "
                                + "uniqueness across more than two entities is unsatisfiable for booleans. "
                                + "Falling back to a non-unique value — the constraint will fail to create.",
                        ownerName, property.name(), type);
                yield Boolean.FALSE;
            }
            case POINT, DURATION -> {
                log.warn("Property {}.{} of type {} participates in a uniqueness constraint but the "
                                + "seeder has no per-index generator for this type. Property will be skipped; "
                                + "the constraint will fail to create.",
                        ownerName, property.name(), type);
                yield null;
            }
            default -> scalarValue(parsed.get().base(), index, "");
        };
        return wrapIfArray(parsed.get(), scalar);
    }

    /**
     * The type-to-value mapping shared by both paths: LONG and DOUBLE are the slot number itself,
     * temporal types advance their base by it, STRING prefixes it, BOOLEAN alternates, and
     * POINT / DURATION have no generator. The unique path supplies an empty prefix (bare index
     * strings); the ordinal path prefixes {@code value_}.
     */
    private static Object scalarValue(PropertyType base, long slot, String stringPrefix) {
        return switch (base) {
            case LONG -> slot;
            case DOUBLE -> (double) slot;
            case BOOLEAN -> slot % 2 != 0;
            case STRING -> stringPrefix + slot;
            case DATE -> DATE_BASE.plusDays(slot);
            case DATE_TIME -> ZONED_BASE.plus(Duration.ofSeconds(slot));
            case LOCAL_DATE_TIME -> LOCAL_BASE.plus(Duration.ofSeconds(slot));
            case TIME -> OFFSET_TIME_BASE.plus(Duration.ofSeconds(slot % 86400));
            case LOCAL_TIME -> LOCAL_TIME_BASE.plus(Duration.ofSeconds(slot % 86400));
            case POINT, DURATION -> null;
        };
    }

    /**
     * Wraps {@code scalar} in a list when {@code parsed} describes an array type. A null scalar
     * (POINT / DURATION, which have no generator) passes through unwrapped so the property is
     * skipped rather than stored as an empty list.
     */
    private static Object wrapIfArray(PropertyType.Parsed parsed, Object scalar) {
        if (scalar == null || !parsed.array()) {
            return scalar;
        }
        return List.of(scalar);
    }

    private static String firstType(List<String> types) {
        if (types == null || types.isEmpty()) {
            return "String";
        }
        return types.getFirst();
    }

    @Override
    public Object generate(String ownerName, PropertyInfo property, long index, boolean mustBeUnique) {
        var type = firstType(property.types());
        if (mustBeUnique) {
            return generateUnique(ownerName, property, type, index);
        }
        var distinct = property.distinctValueCount();
        var ordinal = (distinct != null && distinct >= 1 && !property.distinctValueCountCapped())
                ? index % distinct
                : index;
        return generateByOrdinal(type, ordinal);
    }
}
