package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.List;

/**
 * One connectivity pattern for a relationship type. It records the start label set, the end label
 * set and the relationship count for that pattern.
 *
 * Label lists are sorted on construction, so equality ignores query order. Rows stay separate:
 * {@code ["A","B"] → ["E"]} and {@code ["A"] → ["E"]} are distinct patterns. A multi-label endpoint
 * never reduces to one label.
 */
public record Connection(List<String> startLabels, List<String> endLabels, long count) {

    public Connection {
        startLabels = sortedLabels(startLabels, "start label");
        endLabels = sortedLabels(endLabels, "end label");
        count = ModelValidation.requireCount(count, "Connection count");
    }

    private static List<String> sortedLabels(List<String> labels, String noun) {
        var copy = new ArrayList<>(ModelValidation.copyStrings(labels, noun));
        copy.sort(String::compareTo);
        return List.copyOf(copy);
    }
}
