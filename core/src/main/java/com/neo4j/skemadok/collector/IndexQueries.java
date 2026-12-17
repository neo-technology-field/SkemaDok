package com.neo4j.skemadok.collector;

import org.neo4j.driver.Record;
import org.neo4j.driver.Session;

import java.util.List;

/**
 * Reads the index listing from SHOW INDEXES.
 */
class IndexQueries {

    private final Session session;

    IndexQueries(Session session) {
        this.session = session;
    }

    List<Record> indexRows() {
        return session.executeRead(tx -> tx.run("""
                        SHOW INDEXES
                        YIELD name, type, entityType, labelsOrTypes, properties, state, readCount, options
                        WHERE state <> 'FAILED'
                        RETURN name, type, entityType, labelsOrTypes, properties, state, readCount, options
                        ORDER BY name
                        """).list());
    }
}
