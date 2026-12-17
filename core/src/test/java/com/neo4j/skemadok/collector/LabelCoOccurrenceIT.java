package com.neo4j.skemadok.collector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.AuthTokens;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Opt-in measurement of the co-occurrence scan on a disposable container.
 *
 * This probe runs the production scan on 100,000 synthetic nodes in three label-set sizes. It
 * records elapsed time, query plans, expanded row counts and returned counts. It asserts that the
 * production query and the per-node reference query return the same results.
 *
 * The probe has no recorded performance result. Run it before you quote a figure for the
 * production query. Container hardware and Neo4j version vary, so the probe has no timing gate.
 *
 * The ordinary {@code *IT} run skips this test. Run it with:
 *
 * <pre>
 * mvn test -pl core -Dtest=LabelCoOccurrenceIT -Dskemadok.performanceProbe=true
 * </pre>
 */
@Testcontainers
@EnabledIfSystemProperty(named = "skemadok.performanceProbe", matches = "true")
class LabelCoOccurrenceIT {

    private static final String ADMIN_PASSWORD = "test-password";

    private static final int TWO_LABEL_NODES = 33_334;
    private static final int EIGHT_LABEL_NODES = 33_333;
    private static final int THIRTY_TWO_LABEL_NODES = 33_333;

    /**
     * The query as it stood before Task 6: the pair expansion runs once per node, so the
     * intermediate row count is {@code nodes × labels²}. Kept verbatim as the baseline.
     */
    private static final String LEGACY_QUERY = """
            MATCH (n)
            WHERE size(labels(n)) > 1
            WITH labels(n) AS ls
            UNWIND ls AS a
            UNWIND ls AS b
            WITH a, b WHERE a <= b
            RETURN a, b, count(*) AS cnt
            ORDER BY a, b
            """;

    @Container
    static final Neo4jContainer<?> neo4j = new Neo4jContainer<>("neo4j:latest")
            .withAdminPassword(ADMIN_PASSWORD);

    @Test
    void comparesLegacyAndGroupedQueriesOnOneHundredThousandNodes() {
        var twoLabels = labelNames(2, 2);
        var eightLabels = labelNames(8, 8);
        var thirtyTwoLabels = labelNames(32, 32);

        try (Driver driver = GraphDatabase.driver(neo4j.getBoltUrl(),
                AuthTokens.basic("neo4j", ADMIN_PASSWORD));
             Session session = driver.session()) {

            loadNodes(session, 2, twoLabels, TWO_LABEL_NODES);
            loadNodes(session, 8, eightLabels, EIGHT_LABEL_NODES);
            loadNodes(session, 32, thirtyTwoLabels, THIRTY_TWO_LABEL_NODES);

            assertSortedCollectIdiom(session);
            var combinations = combinationCount(session);
            var totals = nodeTotals(twoLabels, eightLabels, thirtyTwoLabels);

            // Execution order is fixed and undeclared by the harness as a controlled comparison: the diagnostic below and the load already touch the store, and each query is timed once, grouped before legacy. No cache or compilation advantage is established for either query; this is a single sample.
            var grouped = measure(session, LabelEvidenceQueries.CO_OCCURRENCE_QUERY, totals);
            var legacy = measure(session, LEGACY_QUERY, totals);

            assertSamePopulations(legacy.populations(), grouped.populations());
            assertEquals(3L, combinations,
                    "The three label-set sizes must remain three distinct combinations");

            // PROFILE re-executes the query; its plan text carries the actual rows per operator, which is the row-expansion evidence. Timings above are unprofiled.
            var groupedPlan = profilePlan(session, LabelEvidenceQueries.CO_OCCURRENCE_QUERY);
            var legacyPlan = profilePlan(session, LEGACY_QUERY);

            report(twoLabels.size(), eightLabels.size(), thirtyTwoLabels.size(), combinations,
                    grouped, legacy, groupedPlan, legacyPlan);
        }
    }

    /**
     * Synthetic label names. Generated rather than hand-written so the sizes stay honest
     * if the node counts above change.
     */
    private static List<String> labelNames(int group, int count) {
        var labels = new ArrayList<String>(count);
        for (int i = 1; i <= count; i++) {
            labels.add("PerfProbe%02dL%02d".formatted(group, i));
        }
        return labels;
    }

    private static void loadNodes(Session session, int group, List<String> labels, int count) {
        var pattern = labels.stream()
                .map(label -> ":`%s`".formatted(label))
                .collect(Collectors.joining());
        session.run("""
                UNWIND range(1, %d) AS i
                CALL {
                    WITH i
                    CREATE (n%s {probeId: %d * 1000000 + i})
                } IN TRANSACTIONS OF 5000 ROWS
                """.formatted(count, pattern, group)).consume();
    }

    /**
     * Pins the ordering idiom the production query relies on: {@code ORDER BY} before an
     * aggregating {@code collect()} yields an element-wise sorted list. Without it,
     * combinations could split on label order and the grouping would lose its saving.
     */
    private static void assertSortedCollectIdiom(Session session) {
        var sorted = session.run("""
                        UNWIND ['bravo', 'alpha', 'charlie'] AS value
                        WITH value
                        ORDER BY value
                        WITH collect(value) AS sorted
                        RETURN sorted
                        """).single().get("sorted").asList(value -> value.asString());
        assertEquals(List.of("alpha", "bravo", "charlie"), sorted,
                "ORDER BY before collect() must produce an element-wise sorted list");
    }

    /**
     * Counts distinct canonical combinations with the same grouping order as the production
     * scan, so the diagnostic does not itself canonicalise per node.
     */
    private static long combinationCount(Session session) {
        return session.run("""
                        MATCH (n)
                        WHERE size(labels(n)) > 1
                        WITH labels(n) AS rawLabels, count(*) AS rawPopulation
                        UNWIND rawLabels AS label
                        WITH rawLabels, rawPopulation, label
                        ORDER BY label
                        WITH rawLabels, rawPopulation, collect(label) AS canonicalLabels
                        WITH canonicalLabels, sum(rawPopulation) AS combinationPopulation
                        RETURN count(*) AS combinations
                        """).single().get("combinations").asLong();
    }

    /**
     * The plan of a profiled execution. {@code EXPLAIN} returns no records to the client, so its plan
     * comes from the consumed summary. {@code PROFILE} is retained because its plan carries the actual
     * rows per operator, which is the expansion evidence this probe needs. It runs the query again,
     * so its extra cost sits outside the timed runs.
     */
    private static String profilePlan(Session session, String query) {
        return session.run("PROFILE\n" + query).consume().plan().toString();
    }

    private static Map<String, Long> nodeTotals(List<String> twoLabels, List<String> eightLabels,
            List<String> thirtyTwoLabels) {
        var totals = new HashMap<String, Long>();
        twoLabels.forEach(label -> totals.put(label, (long) TWO_LABEL_NODES));
        eightLabels.forEach(label -> totals.put(label, (long) EIGHT_LABEL_NODES));
        thirtyTwoLabels.forEach(label -> totals.put(label, (long) THIRTY_TWO_LABEL_NODES));
        return Map.copyOf(totals);
    }

    private static void assertSamePopulations(com.neo4j.skemadok.model.LabelEvidenceSet expected,
            com.neo4j.skemadok.model.LabelEvidenceSet actual) {
        assertEquals(expected.values().stream().map(com.neo4j.skemadok.model.LabelEvidence::label).toList(),
                actual.values().stream().map(com.neo4j.skemadok.model.LabelEvidence::label).toList(),
                "Grouped and legacy scans must expose the same labels");
        for (var expectedLabel : expected.values()) {
            var label = expectedLabel.label();
            var actualLabel = actual.get(label);
            assertEquals(expectedLabel.nodesWithOtherLabels(),
                    actualLabel.nodesWithOtherLabels(),
                    "Grouped and legacy diagonal totals must agree for " + label);
            assertEquals(expectedLabel.statistics().coLabels(),
                    actualLabel.statistics().coLabels(),
                    "Grouped and legacy co-labels must agree for " + label);
            for (var other : expectedLabel.statistics().coLabels()) {
                assertEquals(expectedLabel.overlaps().countWith(other),
                        actualLabel.overlaps().countWith(other),
                        "Grouped and legacy pair counts must agree for " + label + " and " + other);
            }
        }
    }

    private static Measurement measure(Session session, String query, Map<String, Long> totals) {
        var started = System.nanoTime();
        var records = session.run(query).list();
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        var builder = new LabelCollectionBuilder();
        totals.forEach((label, count) ->
                builder.registerLabel(label, count, com.neo4j.skemadok.model.Properties.empty()));
        records.forEach(record -> {
            var first = record.get("a").asString();
            var second = record.get("b").asString();
            var count = record.get("cnt").asLong();
            if (first.equals(second)) {
                builder.addMultiLabelNodes(first, count);
            } else {
                builder.addOverlap(first, second, count);
            }
        });
        return new Measurement(elapsed, records.size(), builder.buildEvidence());
    }

    private static void report(int twoLabels, int eightLabels, int thirtyTwoLabels, long combinations,
            Measurement grouped, Measurement legacy, String groupedPlan, String legacyPlan) {
        long nodes = (long) TWO_LABEL_NODES + EIGHT_LABEL_NODES + THIRTY_TWO_LABEL_NODES;
        long legacyRows = (long) TWO_LABEL_NODES * twoLabels * twoLabels
                + (long) EIGHT_LABEL_NODES * eightLabels * eightLabels
                + (long) THIRTY_TWO_LABEL_NODES * thirtyTwoLabels * thirtyTwoLabels;
        long groupedRows = (long) twoLabels * twoLabels
                + (long) eightLabels * eightLabels
                + (long) thirtyTwoLabels * thirtyTwoLabels;
        var populations = grouped.populations();
        long returnedPairs = populations.values().stream()
                .filter(label -> !label.statistics().coLabels().isEmpty())
                .count();
        long returnedCountSum = populations.values().stream()
                .mapToLong(com.neo4j.skemadok.model.LabelEvidence::nodesWithOtherLabels)
                .sum()
                + populations.values().stream()
                .flatMap(label -> label.statistics().coLabels().stream()
                        .map(other -> label.overlaps().countWith(other)))
                .mapToLong(Long::longValue)
                .sum() / 2;

        System.out.printf("""
                === SkemaDok label co-occurrence probe ===
                nodes: %d (2 labels: %d, 8 labels: %d, 32 labels: %d)
                distinct label combinations: %d
                expanded rows before the a <= b filter: legacy %d, grouped %d
                rows returned by the query: %d
                sum of returned counts (diagonals plus one direction of each pair): %d
                grouped elapsed: %d ms
                legacy elapsed: %d ms
                grouped/legacy ratio: %.4f
                --- grouped plan ---
                %s
                --- legacy plan ---
                %s
                """.formatted(nodes, TWO_LABEL_NODES, EIGHT_LABEL_NODES, THIRTY_TWO_LABEL_NODES,
                combinations, legacyRows, groupedRows, returnedPairs, returnedCountSum,
                grouped.elapsed().toMillis(), legacy.elapsed().toMillis(),
                (double) grouped.elapsed().toNanos() / legacy.elapsed().toNanos(),
                groupedPlan, legacyPlan));
    }

    private record Measurement(
            Duration elapsed,
            int returnedRows,
            com.neo4j.skemadok.model.LabelEvidenceSet populations) {
    }
}
