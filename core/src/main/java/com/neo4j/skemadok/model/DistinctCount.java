package com.neo4j.skemadok.model;

import java.util.Objects;

/**
 * Distinct-value evidence for one property.
 *
 * <p>The previous representation used independent count and capped flags, which allowed
 * contradictory combinations such as "capped with no count" and made zero indistinguishable
 * from unknown. A single kind plus an optional count makes every valid state expressible and
 * every invalid one impossible to construct. {@code EXACT(0)} is valid observed evidence: it
 * is not an instruction to delete the property.
 */
public record DistinctCount(Kind kind, Long count) {

    public enum Kind {
        UNKNOWN,
        EXACT,
        LOWER_BOUND
    }

    public DistinctCount {
        Objects.requireNonNull(kind, "Distinct-count kind must not be null");
        if (kind == Kind.UNKNOWN && count != null) {
            throw new IllegalArgumentException("UNKNOWN must not carry a count");
        }
        if (kind != Kind.UNKNOWN && (count == null || count < 0)) {
            throw new IllegalArgumentException("Known counts must be non-negative");
        }
    }

    public static DistinctCount unknown() {
        return new DistinctCount(Kind.UNKNOWN, null);
    }

    public static DistinctCount exact(long count) {
        return new DistinctCount(Kind.EXACT, count);
    }

    public static DistinctCount lowerBound(long count) {
        return new DistinctCount(Kind.LOWER_BOUND, count);
    }

    /**
     * Whether this is an exact, non-zero observation. The seeder's fallback decision needs
     * exactly that distinction. Unknown and lower-bound values are not proof of a value.
     */
    public boolean exactPositive() {
        return kind == Kind.EXACT && count > 0;
    }
}
