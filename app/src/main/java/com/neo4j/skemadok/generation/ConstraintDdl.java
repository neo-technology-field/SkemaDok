package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.ConstraintType;
import com.neo4j.skemadok.model.EntityKind;

import java.util.List;

/**
 * Renders the {@code CREATE CONSTRAINT} Cypher for a captured {@link ConstraintDefinition}.
 *
 * <p>Kinds are matched through {@link ConstraintType}, which covers the spellings reported
 * across Neo4j versions. Unknown or unrenderable types return {@code null} so the caller
 * can skip them with a warning rather than crash.
 */
public final class ConstraintDdl {

    private ConstraintDdl() {
    }

    /**
     * @return the {@code CREATE CONSTRAINT} Cypher for {@code constraint}, or {@code null}
     * when the type is unsupported or the entry has no target name or members.
     */
    public static String build(ConstraintDefinition constraint) {
        var kind = constraint.kind();
        if (kind.isEmpty()) {
            return null;
        }
        var isNode = constraint.target().kind() == EntityKind.NODE;
        var labelOrType = constraint.target().names().isEmpty()
                ? null
                : constraint.target().names().getFirst();
        if (labelOrType == null || constraint.properties().isEmpty()) {
            return null;
        }
        var propList = constraint.properties().stream()
                .map(property -> (isNode ? "n." : "r.") + "`" + property + "`")
                .toList();
        var pattern = isNode
                ? "(n:`" + labelOrType + "`)"
                : "()-[r:`" + labelOrType + "`]-()";
        var name = "`" + constraint.name() + "`";

        return switch (kind.get()) {
            case NODE_PROPERTY_UNIQUENESS, RELATIONSHIP_PROPERTY_UNIQUENESS ->
                    "CREATE CONSTRAINT " + name
                            + " IF NOT EXISTS FOR " + pattern
                            + " REQUIRE " + asSingleOrTuple(propList) + " IS UNIQUE";
            case NODE_KEY -> "CREATE CONSTRAINT " + name
                    + " IF NOT EXISTS FOR " + pattern
                    + " REQUIRE " + asSingleOrTuple(propList) + " IS NODE KEY";
            case RELATIONSHIP_KEY -> "CREATE CONSTRAINT " + name
                    + " IF NOT EXISTS FOR " + pattern
                    + " REQUIRE " + asSingleOrTuple(propList) + " IS RELATIONSHIP KEY";
            case NODE_PROPERTY_EXISTENCE, RELATIONSHIP_PROPERTY_EXISTENCE ->
                    "CREATE CONSTRAINT " + name
                            + " IF NOT EXISTS FOR " + pattern
                            + " REQUIRE " + propList.getFirst() + " IS NOT NULL";
            // Property-type constraints need the propertyType column, which the collector does not capture. The graph-type kinds exist only as part of a graph type and cannot be recreated standalone.
            default -> null;
        };
    }

    private static String asSingleOrTuple(List<String> propRefs) {
        if (propRefs.size() == 1) {
            return propRefs.getFirst();
        }
        return "(" + String.join(", ", propRefs) + ")";
    }
}
