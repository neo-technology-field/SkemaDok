package com.neo4j.skemadok.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The authoritative definition of one schema constraint.
 *
 * The record owns the name, reported type, target, ordered members and tuple statistics. A lookup
 * returns the stored instance. The stored type supplies the semantics.
 *
 * An unknown reported type stays as text, not a closed enum. Known aliases normalise to one
 * canonical spelling, so equal definitions compare equal and encode the same on every server
 * dialect. A member on an inherited property stays on the declared target. Ownership attribution
 * never moves the constraint.
 */
public record ConstraintDefinition(
        String name,
        String type,
        EntityTarget target,
        List<String> properties,
        ConstraintStatistics statistics) {

    private static final Set<ConstraintType> UNIQUENESS_KINDS = Set.of(
            ConstraintType.NODE_PROPERTY_UNIQUENESS,
            ConstraintType.RELATIONSHIP_PROPERTY_UNIQUENESS,
            ConstraintType.NODE_KEY,
            ConstraintType.RELATIONSHIP_KEY);

    private static final Set<ConstraintType> EXISTENCE_KINDS = Set.of(
            ConstraintType.NODE_KEY,
            ConstraintType.RELATIONSHIP_KEY);

    public ConstraintDefinition {
        name = ModelValidation.requireName(name, "Constraint name");
        type = ConstraintType.normalise(ModelValidation.requireText(type, "Constraint type"));
        target = Objects.requireNonNull(target, "Constraint target must not be null");
        properties = ModelValidation.copyOrderedNames(properties, "constraint member");
        statistics = Objects.requireNonNull(statistics, "Constraint statistics must not be null");

        if (statistics.tupleDistinctCount() != null && ConstraintType.isRecognised(type)) {
            var uniqueness = ConstraintType.parse(type).filter(UNIQUENESS_KINDS::contains).isPresent();
            if (!uniqueness || properties.size() <= 1) {
                throw new IllegalArgumentException(
                        "Non-composite constraint must not carry a tuple distinct count: " + name);
            }
        }
    }

    /**
     * The interpreted constraint kind, empty for a type this build does not recognise.
     */
    public Optional<ConstraintType> kind() {
        return ConstraintType.parse(type);
    }

    /**
     * Whether the constraint enforces uniqueness of its members, for nodes or relationships.
     */
    public boolean uniqueness() {
        return kind().filter(UNIQUENESS_KINDS::contains).isPresent();
    }

    /**
     * Whether the constraint guarantees that its members exist. Only KEY constraints do.
     */
    public boolean guaranteesExistence() {
        return kind().filter(EXISTENCE_KINDS::contains).isPresent();
    }

    /**
     * Returns true for a uniqueness constraint with more than one member. Such a constraint can carry
     * tuple statistics.
     */
    public boolean composite() {
        return uniqueness() && properties.size() > 1;
    }
}
