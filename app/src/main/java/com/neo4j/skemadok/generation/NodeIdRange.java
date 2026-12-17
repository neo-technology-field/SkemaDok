package com.neo4j.skemadok.generation;

/**
 * A half-open slice of the dense {@code __seedId} space.
 *
 * <p>The start is included and the end is excluded, which lets adjacent ranges share a
 * boundary without overlap. An empty range is valid and covers nothing. It appears when a
 * hierarchy child or tag claims no rows this run. Negative or reversed ranges are
 * programming errors and fail at construction.
 */
public record NodeIdRange(long startInclusive, long endExclusive) {

    public NodeIdRange {
        if (startInclusive < 0 || endExclusive < startInclusive) {
            throw new IllegalArgumentException("Invalid node ID range");
        }
    }

    public long size() {
        return endExclusive - startInclusive;
    }

    public boolean contains(long id) {
        return id >= startInclusive && id < endExclusive;
    }
}
