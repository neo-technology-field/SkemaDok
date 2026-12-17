package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Collected relationship facts: the count and each distinct endpoint pattern.
 *
 * Connections sort by descending count, then endpoint labels. The order is part of the saved
 * document. Two collections with the same facts compare equal regardless of query result order.
 */
public record RelationshipStatistics(long count, List<Connection> connections) {

    public RelationshipStatistics {
        count = ModelValidation.requireCount(count, "Relationship count");
        connections = sortedConnections(connections);
    }

    private static List<Connection> sortedConnections(List<Connection> connections) {
        var copy = new ArrayList<>(ModelValidation.copyList(connections, "Connection"));
        copy.sort(Comparator
                .comparingLong(Connection::count).reversed()
                .thenComparing(Connection::startLabels, RelationshipStatistics::compareLabels)
                .thenComparing(Connection::endLabels, RelationshipStatistics::compareLabels));
        return List.copyOf(copy);
    }

    private static int compareLabels(List<String> first, List<String> second) {
        for (int index = 0; index < Math.min(first.size(), second.size()); index++) {
            var comparison = first.get(index).compareTo(second.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(first.size(), second.size());
    }
}
