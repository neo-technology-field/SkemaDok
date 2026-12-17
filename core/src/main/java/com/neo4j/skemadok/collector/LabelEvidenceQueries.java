package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.CollectedLabel;
import com.neo4j.skemadok.model.LabelEvidenceSet;
import org.neo4j.driver.Session;

import java.util.List;

/**
 * Runs the label co-occurrence scan and turns its rows into typed evidence.
 */
class LabelEvidenceQueries {

    private final Session session;

    LabelEvidenceQueries(Session session) {
        this.session = session;
    }

    /**
     * Collects label co-occurrence into pair counts. It groups raw label lists first. Memory stays
     * proportional to raw label-list diversity, not to the multi-label node count. A schema with one
     * repeated combination and millions of nodes stores one row per list.
     *
     * The code then canonicalises each list and sums identical canonical lists. It expands only those
     * combinations into unordered pairs. The order matters for memory. Canonicalising before the first
     * grouping would sort every node list.
     *
     * The node scan is unavoidable. Sort and pair expansion still scale with the number of distinct
     * label-list orders.
     */
    static final String CO_OCCURRENCE_QUERY = """
            MATCH (n)
            WHERE size(labels(n)) > 1
            WITH labels(n) AS rawLabels, count(*) AS rawPopulation
            UNWIND rawLabels AS label
            WITH rawLabels, rawPopulation, label
            ORDER BY label
            WITH rawLabels, rawPopulation, collect(label) AS canonicalLabels
            WITH canonicalLabels, sum(rawPopulation) AS combinationPopulation
            UNWIND canonicalLabels AS a
            UNWIND canonicalLabels AS b
            WITH a, b, combinationPopulation
            WHERE a <= b
            RETURN a, b, sum(combinationPopulation) AS cnt
            ORDER BY a, b
            """;

    /**
     * Turns the co-occurrence scan into typed evidence: for each label, how many of its
     * nodes carry at least one further label (the diagonal, {@code a = b}). For each
     * unordered label pair, how many nodes carry both.
     *
     * <p>The builder is created inside the managed-read callback. A driver retry then starts
     * from empty state, so partially delivered rows are not mistaken for duplicates and no
     * population is counted twice.
     */
    LabelEvidenceSet collect(List<CollectedLabel> labels) {
        return session.executeRead(transaction -> {
            var builder = new LabelCollectionBuilder();
            for (var label : labels) {
                builder.registerLabel(label.population().label(),
                        label.population().nodeCount(), label.properties());
            }
            transaction.run(CO_OCCURRENCE_QUERY).stream().forEach(record -> {
                var first = record.get("a").asString();
                var second = record.get("b").asString();
                var count = record.get("cnt").asLong();
                if (first.equals(second)) {
                    builder.addMultiLabelNodes(first, count);
                } else {
                    builder.addOverlap(first, second, count);
                }
            });
            return builder.buildEvidence();
        });
    }
}
