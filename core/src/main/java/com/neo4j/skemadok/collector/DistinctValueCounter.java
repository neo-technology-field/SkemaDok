package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DistinctCount;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyStatistics;
import com.neo4j.skemadok.model.PropertyType;
import org.neo4j.driver.Session;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Computes distinct-value counts for scalar node properties with a capped dedupe query.
 *
 * The cap fixes query cost for one collection run. A result at or below the cap is exact. A result
 * of {@code cap + 1} becomes a lower bound at the cap.
 *
 * A single-property node UNIQUENESS or NODE KEY constraint supplies an exact count without a dedupe
 * scan. The count matches the nodes that hold the property, or the label count for a NODE KEY. The
 * count stays exact above the cap.
 */
class DistinctValueCounter {

    private final boolean enabled;
    private final int cap;
    private final Constraints constraints;

    DistinctValueCounter(boolean enabled, int cap, Constraints constraints) {
        this.enabled = enabled;
        this.cap = cap;
        this.constraints = constraints;
    }

    /**
     * Array-typed properties are skipped. Counting distinct array values costs much and gives a weak
     * cardinality signal.
     */
    static boolean isArrayType(List<String> types) {
        return types.stream().anyMatch(PropertyType::isArray);
    }

    /**
     * Interprets a raw dedupe count against the cap. A value above the cap becomes
     * {@link DistinctCount#lowerBound(long)} at the cap.
     */
    static Property applyCount(Property property, long rawCount, int cap) {
        return property.withStatistics(withDistinctCount(property.statistics(),
                rawCount > cap ? DistinctCount.lowerBound(cap) : DistinctCount.exact(rawCount)));
    }

    /**
     * Applies an exact count from a uniqueness constraint or key constraint. The count stays exact
     * even above the cap.
     */
    static Property applyExactCount(Property property, long exactCount) {
        return property.withStatistics(withDistinctCount(property.statistics(),
                DistinctCount.exact(exactCount)));
    }

    private static PropertyStatistics withDistinctCount(PropertyStatistics statistics,
            DistinctCount distinctCount) {
        return new PropertyStatistics(statistics.types(), statistics.nullable(), distinctCount);
    }

    /**
     * Counts a property when it is enabled and scalar. A constraint shortcut skips the query. Otherwise
     * the method runs the capped dedupe query and applies the count.
     */
    Property count(Session session, String label, Property property) {
        var constraint = shortcut(label, property);
        if (constraint.isPresent()) {
            return applyExactCount(property, collectConstrainedCount(session, label,
                    constraint.get()));
        }
        if (!enabled || isArrayType(property.statistics().types())) {
            return property;
        }
        return applyCount(property, collectRawCount(session, label, property.name()), cap);
    }

    /**
     * Returns the single-property node constraint that gives an exact count, when counting is enabled
     * and the property is scalar.
     */
    Optional<ConstraintDefinition> shortcut(String label, Property property) {
        if (!enabled || isArrayType(property.statistics().types())) {
            return Optional.empty();
        }
        return constraints.uniqueForNode(label).stream()
                .filter(constraint -> constraint.properties().size() == 1)
                .filter(constraint -> constraint.properties().contains(property.name()))
                .findFirst();
    }

    /**
     * Counts nodes for a constraint-protected property. A NODE KEY guarantees that every node has the
     * property, so the count store gives the answer. A UNIQUENESS constraint allows missing properties,
     * so the query counts nodes through the constraint backing range index.
     */
    private long collectConstrainedCount(Session session, String label,
            ConstraintDefinition constraint) {
        var escapedLabel = CypherIdentifiers.escape(label);
        if (constraint.guaranteesExistence()) {
            return session.executeRead(tx -> tx.run(
                    """
                            MATCH (n:`%s`) RETURN count(n) AS cnt
                            """.formatted(escapedLabel)
            ).single()).get("cnt").asLong();
        }
        return session.executeRead(tx -> tx.run(
                """
                        MATCH (n:`%s`) WHERE n[$property] IS NOT NULL RETURN count(n) AS cnt
                        """.formatted(escapedLabel),
                Map.of("property", constraint.properties().getFirst())
        ).single()).get("cnt").asLong();
    }

    /**
     * Counts distinct tuples for a composite uniqueness or key group. The node count is the tuple count
     * because the constraint makes tuples unique. A NODE KEY group counts the whole label. A UNIQUENESS
     * group counts nodes that hold every member.
     *
     * @return the exact tuple count, or {@code null} when counting is disabled
     */
    Long countTupleHolders(Session session, String label, ConstraintDefinition constraint) {
        if (!enabled) {
            return null;
        }
        var escapedLabel = CypherIdentifiers.escape(label);
        if (constraint.guaranteesExistence()) {
            return session.executeRead(tx -> tx.run(
                    """
                            MATCH (n:`%s`) RETURN count(n) AS cnt
                            """.formatted(escapedLabel)
            ).single()).get("cnt").asLong();
        }
        return session.executeRead(tx -> tx.run(
                """
                        MATCH (n:`%s`) WHERE all(p IN $props WHERE n[p] IS NOT NULL)
                        RETURN count(n) AS cnt
                        """.formatted(escapedLabel),
                Map.of("props", constraint.properties())
        ).single()).get("cnt").asLong();
    }

    /**
     * Runs the capped dedupe query for one label/property pair.
     *
     * @return the raw result: an exact count when {@code <= cap}, or {@code cap+1} when capped
     */
    private long collectRawCount(Session session, String label, String property) {
        var escapedLabel = CypherIdentifiers.escape(label);
        return session.executeRead(tx -> tx.run(
                """
                        MATCH (n:`%s`) WHERE n[$property] IS NOT NULL
                        WITH DISTINCT n[$property] AS v LIMIT $limit
                        RETURN count(v) AS distinctCount
                        """.formatted(escapedLabel),
                Map.of("property", property, "limit", cap + 1L)
        ).single()).get("distinctCount").asLong();
    }
}
