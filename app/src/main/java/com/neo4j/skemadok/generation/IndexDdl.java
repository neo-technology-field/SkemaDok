package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.EntityKind;
import com.neo4j.skemadok.model.SchemaIndex;

import java.util.Locale;

/**
 * Renders the {@code CREATE INDEX} Cypher for a captured {@link SchemaIndex}.
 *
 * <p>LOOKUP indexes are auto-managed by Neo4j and never produce DDL. Vector, fulltext, text
 * and point indexes use bespoke syntax that v1 of the seeder does not attempt. Those return
 * {@code null} and are skipped with a debug log by the caller.
 */
public final class IndexDdl {

    private IndexDdl() {
    }

    /**
     * @return the {@code CREATE [RANGE] INDEX} Cypher for {@code index}, or {@code null}
     * when the type is auto-managed, bespoke, or the entry has no target or properties.
     */
    public static String build(SchemaIndex index) {
        var type = index.type().toUpperCase(Locale.ROOT);
        if (type.equals("LOOKUP")) {
            return null;
        }
        if (type.equals("VECTOR") || type.equals("FULLTEXT") || type.equals("TEXT") || type.equals("POINT")) {
            return null;
        }
        if (index.target().names().isEmpty() || index.properties().isEmpty()) {
            return null;
        }

        var isNode = index.target().kind() == EntityKind.NODE;
        var labelOrType = index.target().names().getFirst();
        var pattern = isNode
                ? "(n:`" + labelOrType + "`)"
                : "()-[r:`" + labelOrType + "`]-()";
        var propList = index.properties().stream()
                .map(property -> (isNode ? "n." : "r.") + "`" + property + "`")
                .toList();
        var keyword = type.equals("RANGE") ? "RANGE INDEX" : "INDEX";
        return "CREATE " + keyword + " `" + index.name() + "` IF NOT EXISTS FOR " + pattern
                + " ON (" + String.join(", ", propList) + ")";
    }
}
