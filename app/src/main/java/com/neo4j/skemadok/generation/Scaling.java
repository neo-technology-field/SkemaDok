package com.neo4j.skemadok.generation;

/**
 * Scalar math for translating raw source counts into seeded counts under a {@code --scale}
 * multiplier. The class is separate from the planner so the math is testable in isolation
 * and reusable across any future tooling that needs the same scaling rules.
 */
public final class Scaling {

    private Scaling() {
    }

    /**
     * Scales a node count and rounds to the nearest integer. Any positive source keeps a minimum of one
     * node. Without this floor a small scale can drop a label and the relationships that need it.
     */
    public static long scaledNodeCount(long source, double scale) {
        if (source <= 0L) {
            return 0L;
        }
        return Math.max(1L, Math.round(source * scale));
    }

    /**
     * Scales a relationship-source count. Same floor-at-1 rationale as
     * {@link #scaledNodeCount(long, double)}. The per-pair capacity cap is applied by the
     * planner separately.
     */
    public static long scaledRelCount(long source, double scale) {
        if (source <= 0L) {
            return 0L;
        }
        var scaled = Math.round(source * scale);
        return Math.max(1L, scaled);
    }

    /**
     * Multiplies two longs and saturates at {@link Long#MAX_VALUE} instead of wrapping to a negative.
     * Computes the maximum number of relationships between two node pools.
     */
    public static long saturatingMultiply(long a, long b) {
        if (a == 0L || b == 0L) {
            return 0L;
        }
        if (a > Long.MAX_VALUE / b) {
            return Long.MAX_VALUE;
        }
        return a * b;
    }
}
