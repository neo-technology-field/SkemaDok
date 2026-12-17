package com.neo4j.skemadok.model;

/**
 * Optional tuple-distinct count for a composite constraint.
 *
 * The count is null when distinct counting is disabled. Zero is a real count.
 */
public record ConstraintStatistics(Long tupleDistinctCount) {

    public ConstraintStatistics {
        if (tupleDistinctCount != null) {
            tupleDistinctCount = ModelValidation.requireCount(tupleDistinctCount, "Tuple distinct count");
        }
    }
}
