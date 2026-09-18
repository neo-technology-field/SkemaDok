package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.PropertyInfo;
import com.neo4j.skemadok.model.PropertyType;
import org.neo4j.driver.Session;

import java.util.List;
import java.util.Map;

/**
 * Computes distinct-value counts for scalar node properties using a capped dedupe query
 * ({@code WITH DISTINCT ... LIMIT cap+1}) instead of an unbounded {@code count(DISTINCT ...)}
 * scan — the project has already been burned once by an unbounded schema-introspection
 * procedure at scale ({@code db.schema.relTypeProperties()}). The cap is fixed for a whole
 * collection run, so it lives on the instance rather than being threaded through every call.
 */
class DistinctValueCounter {

    private final boolean enabled;
    private final int cap;

    DistinctValueCounter(boolean enabled, int cap) {
        this.enabled = enabled;
        this.cap = cap;
    }

    /**
     * Returns {@code property} unchanged when counting is disabled, or for array types
     * (distinctness over array values isn't a meaningful cardinality signal); otherwise runs
     * the capped dedupe query for {@code label}/{@code property.name()} and returns the
     * property with its distinct-value count applied.
     */
    PropertyInfo count(Session session, String label, PropertyInfo property) {
        if (!enabled || isArrayType(property.types())) {
            return property;
        }
        return applyCount(property, collectRawCount(session, label, property.name()), cap);
    }

    /**
     * Array-typed properties (e.g. {@code StringArray}) are excluded — distinctness over
     * array values is both expensive and not a meaningful cardinality signal.
     */
    static boolean isArrayType(List<String> types) {
        return types.stream().anyMatch(PropertyType::isArray);
    }

    /**
     * Interprets a raw dedupe-then-limit result against its cap. A raw count of {@code cap+1}
     * means "more than {@code cap}" — the true count is unknown, so it is reported as the cap
     * value with {@code distinctValueCountCapped=true} rather than a misleading exact number.
     */
    static PropertyInfo applyCount(PropertyInfo property, long rawCount, int cap) {
        boolean capped = rawCount > cap;
        return property.withDistinctValueCount(capped ? cap : rawCount, capped);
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
