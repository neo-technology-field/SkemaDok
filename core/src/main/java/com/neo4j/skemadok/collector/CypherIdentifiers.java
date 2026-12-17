package com.neo4j.skemadok.collector;

/**
 * Escaping for label/relationship-type names interpolated into backtick-quoted Cypher
 * identifiers. Centralised so the escaping rule only needs to change in one place.
 */
final class CypherIdentifiers {

    private CypherIdentifiers() {
    }

    /**
     * Escapes {@code identifier} for safe interpolation inside a backtick-quoted Cypher
     * identifier, e.g. {@code MATCH (n:`<escaped>`)}.
     */
    static String escape(String identifier) {
        return identifier.replace("`", "``");
    }
}
