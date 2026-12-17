package com.neo4j.skemadok.collector;

import org.neo4j.driver.Session;

import java.util.List;

/**
 * Runs label inventory and node-count queries.
 */
class LabelQueries {

    private final Session session;

    LabelQueries(Session session) {
        this.session = session;
    }

    List<String> labelNames() {
        return session.executeRead(tx -> tx.run("""
                        CALL db.labels() YIELD label RETURN label ORDER BY label
                        """).list()).stream()
                .map(record -> record.get("label").asString())
                .toList();
    }

    /**
     * Runs the node-count query for a label identifier that the caller has already escaped.
     */
    long nodeCount(String escapedLabel) {
        return session.executeRead(tx -> tx.run(
                        """
                                MATCH (n:`%s`) RETURN count(n) AS cnt
                                """.formatted(escapedLabel)).single())
                .get("cnt").asLong();
    }
}
