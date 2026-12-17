package com.neo4j.skemadok.collector;

import org.neo4j.driver.Record;
import org.neo4j.driver.Session;

import java.util.List;

/**
 * Reads the constraint listing from SHOW CONSTRAINTS.
 */
class ConstraintQueries {

    private final Session session;

    ConstraintQueries(Session session) {
        this.session = session;
    }

    List<Record> constraintRows() {
        return session.executeRead(tx -> tx.run("""
                        SHOW CONSTRAINTS
                        YIELD name, type, entityType, labelsOrTypes, properties
                        RETURN name, type, entityType, labelsOrTypes, properties
                        ORDER BY name
                        """).list());
    }
}
