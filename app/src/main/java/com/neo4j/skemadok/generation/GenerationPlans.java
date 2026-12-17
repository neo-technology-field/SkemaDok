package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.RelationshipType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves how each property of one node label or relationship type must vary to satisfy its
 * uniqueness and key constraints. A property is individually unique, a composite-group member with
 * a shared cycle, or unconstrained.
 *
 * A node-label group uses the shared traversal only when every member has an exact positive count
 * and the run stays within the product of member counts. Otherwise its members use
 * unique-per-index generation. Relationship collection does not supply distinct counts, so every
 * property in a relationship uniqueness constraint uses unique-per-index generation. A
 * single-property uniqueness constraint takes priority before group membership.
 *
 * Only types with a per-slot generator can reproduce cardinality. BOOLEAN has two values. POINT and
 * DURATION are skipped. TIME and LOCAL_TIME wrap each day. DOUBLE and temporal types have bounded
 * exact ranges. Those are generator limits, not traversal limits.
 */
public final class GenerationPlans {

    private static final GenerationPlans EMPTY = new GenerationPlans(Map.of());

    private final Map<String, GenerationMode> modesByProperty;

    private GenerationPlans(Map<String, GenerationMode> modesByProperty) {
        this.modesByProperty = modesByProperty;
    }

    /**
     * @param label the label to plan
     * @param entityCount entities carrying {@code label} in this run. A value above the member-count
     *                    product forces the safe fallback
     * @param constraints the authoritative constraint collection
     */
    public static GenerationPlans forLabel(NodeLabel label, long entityCount,
                                           Constraints constraints) {
        if (label == null || label.properties().isEmpty()) {
            return EMPTY;
        }
        var properties = label.properties().values();
        var byName = new HashMap<String, Property>();
        for (var property : properties) {
            byName.put(property.name(), property);
        }

        var modes = new HashMap<String, GenerationMode>();
        var unique = constraints.uniqueForNode(label.name());
        for (var property : properties) {
            if (individuallyUnique(unique, property.name())) {
                modes.put(property.name(), GenerationMode.UNIQUE);
            }
        }

        var groups = compositeGroups(unique);
        for (var group : groups) {
            if (overlapsAnotherGroup(group, groups)) {
                // Groups sharing a member (Neo4j allows e.g. (a,b) and (a,c) uniqueness to coexist) cannot both use one shared traversal: their cycles are computed independently and can collide. All overlapping groups fall back.
                for (var member : group.properties()) {
                    modes.putIfAbsent(member, GenerationMode.UNIQUE);
                }
                continue;
            }
            var cycles = memberCycles(byName, entityCount, group);
            for (var member : group.properties()) {
                if (cycles == null) {
                    modes.putIfAbsent(member, GenerationMode.UNIQUE);
                } else {
                    modes.putIfAbsent(member, GenerationMode.compositeMember(cycles.get(member)));
                }
            }
        }
        return new GenerationPlans(modes);
    }

    /**
     * Resolves generation modes for the properties of a relationship type.
     * Relationship collection does not supply distinct counts. Composite groups therefore cannot
     * use a shared cycle. Each property in a uniqueness constraint uses a unique value per index.
     */
    public static GenerationPlans forRelationship(RelationshipType type, Constraints constraints) {
        return type == null ? EMPTY : forRelationship(type, type.name(), constraints);
    }

    /**
     * Resolves modes for a specific constraint target. A Parquet file uses its instance name
     * when the relationship type supplies properties for a parameterised family.
     */
    public static GenerationPlans forRelationship(RelationshipType type, String constraintTarget,
                                                  Constraints constraints) {
        if (type == null) {
            return EMPTY;
        }
        var modes = new HashMap<String, GenerationMode>();
        for (var constraint : constraints.uniqueForRelationship(constraintTarget)) {
            for (var property : constraint.properties()) {
                modes.put(property, GenerationMode.UNIQUE);
            }
        }
        return modes.isEmpty() ? EMPTY : new GenerationPlans(modes);
    }

    private static boolean individuallyUnique(List<ConstraintDefinition> constraints, String property) {
        return constraints.stream()
                .filter(constraint -> constraint.properties().size() == 1)
                .anyMatch(constraint -> constraint.properties().contains(property));
    }

    private static List<ConstraintDefinition> compositeGroups(List<ConstraintDefinition> constraints) {
        return constraints.stream().filter(ConstraintDefinition::composite).toList();
    }

    private static boolean overlapsAnotherGroup(ConstraintDefinition group,
                                                List<ConstraintDefinition> groups) {
        for (var other : groups) {
            if (other != group && !Collections.disjoint(group.properties(), other.properties())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns one {@link CompositeValueCycle} per group member, or {@code null} when the group is not
     * eligible. A group is not eligible with a missing exact positive count, or when the run exceeds
     * the product of member counts.
     *
     * The largest count leads. Ties break by property name. Strides use saturating multiplication.
     */
    private static Map<String, CompositeValueCycle> memberCycles(Map<String, Property> byName,
                                                                 long entityCount,
                                                                 ConstraintDefinition group) {
        var counts = new LinkedHashMap<String, Long>();
        long product = 1;
        for (var member : group.properties()) {
            var property = byName.get(member);
            if (property == null) {
                return null;
            }
            var distinct = property.statistics().distinctCount();
            if (!distinct.exactPositive()) {
                return null;
            }
            counts.put(member, distinct.count());
            product = Scaling.saturatingMultiply(product, distinct.count());
        }
        if (counts.isEmpty()) {
            return Map.of();
        }
        if (product < entityCount) {
            return null;
        }

        var ordered = new ArrayList<>(counts.keySet());
        ordered.sort(Comparator.comparingLong((String member) -> counts.get(member))
                .reversed()
                .thenComparing(Comparator.naturalOrder()));
        var leadingCount = counts.get(ordered.getFirst());
        var cycles = new HashMap<String, CompositeValueCycle>();
        cycles.put(ordered.getFirst(), CompositeValueCycle.leading(leadingCount));
        long stride = leadingCount;
        for (var member : ordered.subList(1, ordered.size())) {
            cycles.put(member, CompositeValueCycle.member(leadingCount, counts.get(member), stride));
            stride = Scaling.saturatingMultiply(stride, counts.get(member));
        }
        return cycles;
    }

    public GenerationMode modeOf(String property) {
        return modesByProperty.getOrDefault(property == null ? "" : property, GenerationMode.NONE);
    }
}
