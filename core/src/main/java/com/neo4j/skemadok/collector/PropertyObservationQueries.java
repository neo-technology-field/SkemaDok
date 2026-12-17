package com.neo4j.skemadok.collector;

import org.neo4j.driver.Record;
import org.neo4j.driver.Session;

import java.util.List;

/**
 * Reads the raw property observation rows from db.schema.nodeTypeProperties().
 */
class PropertyObservationQueries {

    private final Session session;

    PropertyObservationQueries(Session session) {
        this.session = session;
    }

    List<Record> observationRows() {
        return session.executeRead(tx -> tx.run("""
                        CALL db.schema.nodeTypeProperties()
                        YIELD nodeLabels, propertyName, propertyTypes, mandatory
                        RETURN nodeLabels, propertyName, propertyTypes, mandatory, size(nodeLabels) AS labelCount
                        """).list());
    }
}
