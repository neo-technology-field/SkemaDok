package com.neo4j.skemadok.collector;

import org.neo4j.driver.Record;
import org.neo4j.driver.Session;

import java.util.List;

/**
 * Reads relationship type names, connection counts and property samples.
 *
 * <p>Every type or representative identifier must already be escaped by the caller.
 */
class RelationshipQueries {

    private final Session session;

    RelationshipQueries(Session session) {
        this.session = session;
    }

    List<String> typeNames() {
        return session.executeRead(tx -> tx.run("""
                        CALL db.relationshipTypes()
                        YIELD relationshipType
                        RETURN relationshipType
                        ORDER BY relationshipType
                        """).list()).stream()
                .map(record -> record.get("relationshipType").asString())
                .toList();
    }

    List<Record> connectionCountRows(String escapedType) {
        return session.executeRead(tx -> tx.run(
                "MATCH (s)-[r:`" + escapedType + "`]->(e) " +
                        "RETURN labels(s) AS startLabels, labels(e) AS endLabels, count(*) AS cnt"
        ).list());
    }

    List<Record> propertyRows(String escapedType) {
        return session.executeRead(tx -> tx.run(
                "MATCH ()-[r:`" + escapedType + "`]->() WITH r LIMIT 1000 " +
                        "UNWIND keys(r) AS propKey " +
                        "RETURN propKey, collect(DISTINCT valueType(r[propKey])) AS types, count(*) AS seen"
        ).list());
    }

    List<Record> distinctConnectionRows(String escapedRepresentative) {
        return session.executeRead(tx -> tx.run(
                "MATCH (s)-[r:`" + escapedRepresentative + "`]->(e) " +
                        "RETURN DISTINCT labels(s) AS startLabels, labels(e) AS endLabels"
        ).list());
    }

    List<Record> distinctPropertyRows(String escapedRepresentative) {
        return session.executeRead(tx -> tx.run(
                "MATCH ()-[r:`" + escapedRepresentative + "`]->() WITH r LIMIT 1000 " +
                        "UNWIND keys(r) AS propKey " +
                        "RETURN propKey, collect(DISTINCT valueType(r[propKey])) AS types"
        ).list());
    }
}
