package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.*;
import java.util.List;

/**
 * Type-aware value generation for seeded nodes and relationships.
 *
 * A property in a UNIQUENESS or KEY constraint varies by {@code index}. A single-property constraint
 * uses unique values. A composite member cycles within its own count (see {@link GenerationMode}).
 * Boolean, spatial and duration types cannot vary per index. The generator flags them so the later
 * constraint creation fails in a clear way.
 *
 * Other properties reproduce cardinality from a collected distinct count. An exact count cycles the
 * values. A capped or missing count gives one value per node.
 */
public class PlaceholderValueGenerator implements PropertyValueGenerator {

    private static final Logger log = LoggerFactory.getLogger(PlaceholderValueGenerator.class);

    private static final LocalDate DATE_BASE = LocalDate.of(2024, 1, 1);
    private static final ZonedDateTime ZONED_BASE = ZonedDateTime.parse("2026-05-17T00:00:00Z");
    private static final LocalDateTime LOCAL_BASE = LocalDateTime.of(2024, 1, 1, 0, 0);
    private static final OffsetTime OFFSET_TIME_BASE = OffsetTime.parse("00:00:00Z");
    private static final LocalTime LOCAL_TIME_BASE = LocalTime.of(0, 0);

    /**
     * Produces a type-appropriate value from an ordinal for cardinality. An exact count cycles within
     * that count. A capped or missing count gives one value per entity. Array values go into a list.
     */
    private static Object generateByOrdinal(String type, long ordinal) {
        var parsed = PropertyType.parse(type);
        if (parsed.isEmpty()) {
            return "value_" + ordinal;
        }
        return wrapIfArray(parsed.get(), scalarValue(parsed.get().base(), ordinal, "value_"));
    }

    /**
     * Produces a value that varies by {@code index} for a UNIQUENESS or KEY constraint. Boolean, spatial
     * and duration types cannot vary per index and fall back with a warning. The later constraint
     * creation then fails instead of accepting duplicates.
     */
    private static Object generateUnique(String entityName, Property property, String type, long index) {
        var parsed = PropertyType.parse(type);
        if (parsed.isEmpty()) {
            return String.valueOf(index);
        }
        var scalar = switch (parsed.get().base()) {
            case BOOLEAN -> {
                log.warn("Property {}.{} is {}-typed and participates in a uniqueness constraint; "
                                + "uniqueness across more than two entities is unsatisfiable for booleans. "
                                + "Falling back to a non-unique value — the constraint will fail to create.",
                        entityName, property.name(), type);
                yield Boolean.FALSE;
            }
            case POINT, DURATION -> {
                log.warn("Property {}.{} of type {} participates in a uniqueness constraint but the "
                                + "seeder has no per-index generator for this type. Property will be skipped; "
                                + "the constraint will fail to create.",
                        entityName, property.name(), type);
                yield null;
            }
            default -> scalarValue(parsed.get().base(), index, "");
        };
        return wrapIfArray(parsed.get(), scalar);
    }

    /**
     * The type-to-value mapping shared by both paths. LONG and DOUBLE use the slot number. Temporal
     * types advance a base by it. STRING adds a prefix. BOOLEAN alternates. POINT and DURATION have no
     * generator. The unique path uses an empty prefix. The ordinal path uses {@code value_} as prefix.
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
    public Object generate(String entityName, Property property, long index, GenerationMode mode) {
        var type = firstType(property.statistics().types());
        return switch (mode.kind()) {
            case UNIQUE -> generateUnique(entityName, property, type, index);
            case COMPOSITE_MEMBER -> generateCompositeMember(entityName, property, type, index, mode.cycle());
            case NONE -> generateUnconstrained(property, type, index);
        };
    }

    private static Object generateUnconstrained(Property property, String type, long index) {
        var distinct = property.statistics().distinctCount();
        var ordinal = distinct.exactPositive() ? index % distinct.count() : index;
        return generateByOrdinal(type, ordinal);
    }

    /**
     * Handles one member of an eligible composite group. The slot comes from the group shared traversal.
     * The member tuple stays unique below the product of member counts. The group realises each member
     * count when the run is long enough. Only an exact count reaches this path.
     */
    private static Object generateCompositeMember(String entityName, Property property,
            String type, long index, CompositeValueCycle cycle) {
        if (!property.statistics().distinctCount().exactPositive()) {
            return generateUnique(entityName, property, type, index);
        }
        return generateByOrdinal(type, cycle.ordinal(index));
    }
}
