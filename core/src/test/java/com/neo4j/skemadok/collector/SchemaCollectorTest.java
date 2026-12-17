package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.SchemaDocument;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.TransactionCallback;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.Value;
import org.neo4j.driver.Values;
import org.neo4j.driver.exceptions.ServiceUnavailableException;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Spliterators;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Failure and escaping rules for label metadata reads, driven through a mocked session.
 *
 * Role inference uses label counts and co-occurrence directly. A silent {@code -1} count or an
 * empty co-occurrence result would produce an invented classification that downstream code cannot
 * tell from real evidence. The tests require the failure to leave the collector. CollectCommand
 * then returns 1 and writes no JSON.
 */
class SchemaCollectorTest {

    @Test
    void labelCountQueryQuotesAndEscapesTheLabel() {
        var database = new FakeDatabase().withLabel("Odd Label`Name", 3);

        database.collect();

        assertTrue(database.queries.stream()
                        .anyMatch(query -> query.contains("MATCH (n:`Odd Label``Name`) RETURN count(n) AS cnt")),
                () -> "Label count must quote and escape the identifier; queries were: " + database.queries);
    }

    @Test
    void coOccurrenceQueryGroupsRawLabelListsBeforeCanonicalising() {
        // Memory before the sort is what distinguishes the accepted shape from the rejected one: grouping whole label lists first keeps the canonicalisation and pair expansion proportional to distinct combinations, not to multi-label nodes.
        var query = LabelEvidenceQueries.CO_OCCURRENCE_QUERY.replaceAll("\\s+", " ").trim();

        var rawGrouping = query.indexOf("WITH labels(n) AS rawLabels, count(*) AS rawPopulation");
        var canonicalisation = query.indexOf("ORDER BY label");
        var regroup = query.indexOf("sum(rawPopulation) AS combinationPopulation");
        var pairExpansion = query.indexOf("UNWIND canonicalLabels AS a");

        assertTrue(rawGrouping >= 0,
                () -> "The scan must aggregate raw label lists with count(*); was: " + query);
        assertTrue(rawGrouping < canonicalisation,
                () -> "Raw label lists must be grouped before anything is sorted; was: " + query);
        assertTrue(canonicalisation < regroup,
                () -> "Canonicalisation must precede regrouping identical canonical lists; was: " + query);
        assertTrue(regroup < pairExpansion,
                () -> "Pair expansion must run once per canonical combination; was: " + query);
        assertFalse(query.contains("UNWIND labels(n) AS label"),
                () -> "Per-node label expansion before aggregation would sort the whole population; was: " + query);
    }

    @Test
    void zeroLabelCountIsAValidPopulation() {
        // A label left in the token store by a deleted node carries no evidence of failure — zero is a real answer and must not be treated as an error.
        var document = new FakeDatabase().withLabel("Residue", 0).collect();

        var label = document.nodeLabels().get("Residue");
        assertEquals(0L, label.statistics().nodeCount());
        assertEquals(LabelRole.ENTITY, label.classification().role());
    }

    @Test
    void labelCountFailureAbortsCollection() {
        var database = new FakeDatabase().withLabel("Broken", 5).failingLabelCount();

        var failure = assertThrows(IllegalStateException.class, database::collect);

        assertTrue(failure.getMessage().contains("Broken"),
                () -> "Failure message must name the label; was: " + failure.getMessage());
        assertTrue(failure.getMessage().toLowerCase(java.util.Locale.ROOT).contains("count"),
                () -> "Failure message must name the operation; was: " + failure.getMessage());
        // CollectCommand logs only getMessage(), so the driver's reason must be in the message — otherwise the operator cannot tell authorisation from timeout.
        assertTrue(failure.getMessage().contains("label count unavailable"),
                () -> "Failure message must carry the underlying reason; was: " + failure.getMessage());
        assertNotNull(failure.getCause(), "The driver failure must be retained as the cause");
    }

    @Test
    void coOccurrenceFailureAbortsCollection() {
        var database = new FakeDatabase().withLabel("Working", 5).failingCoOccurrence();

        var failure = assertThrows(IllegalStateException.class, database::collect);

        assertTrue(failure.getMessage().toLowerCase(java.util.Locale.ROOT).contains("co-occurrence"),
                () -> "Failure message must name the operation; was: " + failure.getMessage());
        assertTrue(failure.getMessage().contains("co-occurrence scan unavailable"),
                () -> "Failure message must carry the underlying reason; was: " + failure.getMessage());
        assertNotNull(failure.getCause(), "The driver failure must be retained as the cause");
    }

    @Test
    void i1ConstraintAndIndexTargetAndMemberOrderArePreserved() {
        // A composite constraint and a composite index declare non-alphabetical order. The order can affect semantics, so the adapter must not sort the server's lists.
        var database = new FakeDatabase()
                .withLabel("Person", 1)
                .withConstraint("person_ref", "UNIQUENESS", "node",
                        List.of("Zulu", "Alpha"), List.of("zeta"))
                .withIndex("person_composite", "RANGE", "node",
                        List.of("Zulu", "Alpha"), List.of("zeta", "alpha"));

        var document = database.collect();
        var constraint = document.constraints().get("person_ref");
        var index = document.indexes().getFirst();

        assertEquals(List.of("Zulu", "Alpha"), constraint.target().names());
        assertEquals(List.of("zeta"), constraint.properties());
        assertEquals(List.of("Zulu", "Alpha"), index.target().names());
        assertEquals(List.of("zeta", "alpha"), index.properties());
    }

    @Test
    void c01ManagedRetryStartsFromAFreshBuilderWithoutDuplicatingRows() {
        // The first attempt delivers a multi-label row and then fails. A managed read retries the whole callback. If the builder lived outside that callback the retry would either count the row twice or reject its own first attempt as a duplicate.
        var database = new FakeDatabase()
                .withLabels(Map.of("Person", 10L, "Employee", 4L))
                .withCoOccurrenceRows(List.of(
                        new CoOccurrence("Person", "Person", 5),
                        new CoOccurrence("Person", "Employee", 3)))
                .retryingAfterPartialCoOccurrence();

        var document = database.collect();

        var person = document.nodeLabels().get("Person");
        assertEquals(10L, person.statistics().nodeCount());
        assertEquals(List.of("Employee"), person.statistics().coLabels());
        var employee = document.nodeLabels().get("Employee");
        assertEquals(List.of("Person"), employee.statistics().coLabels());
        assertEquals(2, database.coOccurrenceAttempts,
                "The managed read must have retried exactly once");
        assertEquals(2, database.queries.stream()
                        .filter(query -> query.contains("size(labels(n)) > 1"))
                        .count(),
                "Both attempts run the same unaltered scan");
    }

    /**
     * Answers each query of one full collect from canned results. An unknown query fails the test, so a
     * missing stub shows as a broken fixture.
     */
    private static final class FakeDatabase {

        private final List<String> queries = new ArrayList<>();
        private final Map<String, Long> labelCounts = new LinkedHashMap<>();
        private List<CoOccurrence> coOccurrenceRows = List.of();
        private List<Record> constraintRows = List.of();
        private List<Record> indexRows = List.of();
        private boolean labelCountFails;
        private boolean coOccurrenceFails;
        private boolean retryAfterPartialCoOccurrence;
        private int coOccurrenceAttempts;

        FakeDatabase withLabel(String label, long labelCount) {
            labelCounts.put(label, labelCount);
            return this;
        }

        FakeDatabase withLabels(Map<String, Long> counts) {
            labelCounts.putAll(counts);
            return this;
        }

        FakeDatabase withCoOccurrenceRows(List<CoOccurrence> rows) {
            this.coOccurrenceRows = List.copyOf(rows);
            return this;
        }

        FakeDatabase withConstraint(String name, String type, String entityType,
                List<String> labels, List<String> properties) {
            this.constraintRows = List.of(constraintRecord(name, type, entityType, labels, properties));
            return this;
        }

        FakeDatabase withIndex(String name, String type, String entityType,
                List<String> labels, List<String> properties) {
            this.indexRows = List.of(indexRecord(name, type, entityType, labels, properties));
            return this;
        }

        FakeDatabase failingLabelCount() {
            this.labelCountFails = true;
            return this;
        }

        FakeDatabase failingCoOccurrence() {
            this.coOccurrenceFails = true;
            return this;
        }

        FakeDatabase retryingAfterPartialCoOccurrence() {
            this.retryAfterPartialCoOccurrence = true;
            return this;
        }

        SchemaDocument collect() {
            return new SchemaCollector(true, 1000)
                    .detectSchema(session(), "bolt://fake", "neo4j", 2);
        }

        private Session session() {
            var session = mock(Session.class);
            var transaction = mock(TransactionContext.class);
            when(session.<Object>executeRead(any())).thenAnswer(invocation -> {
                TransactionCallback<?> callback = invocation.getArgument(0);
                try {
                    return callback.execute(transaction);
                } catch (RuntimeException failure) {
                    if (!retryAfterPartialCoOccurrence) {
                        throw failure;
                    }
                    return callback.execute(transaction);
                }
            });
            when(transaction.run(anyString())).thenAnswer(invocation -> answer(invocation.getArgument(0)));
            return session;
        }

        private Result answer(String query) {
            queries.add(query);
            if (query.contains("dbms.components")) {
                // Version detection degrades to "unknown" by design; keep that path cheap.
                throw new ServiceUnavailableException("components unavailable");
            }
            if (query.contains("SHOW CONSTRAINTS")) {
                return listResult(constraintRows.toArray(Record[]::new));
            }
            if (query.contains("CALL db.labels()")) {
                return listResult(labelCounts.keySet().stream()
                        .map(label -> record("label", textValue(label)))
                        .toArray(Record[]::new));
            }
            if (query.contains("count(n) AS cnt")) {
                if (labelCountFails) {
                    throw new ServiceUnavailableException("label count unavailable");
                }
                var label = labelCounts.keySet().stream()
                        .filter(candidate -> query.contains("`" + CypherIdentifiers.escape(candidate) + "`"))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError(
                                "No count fixture for query: " + query));
                return singleResult(record("cnt", longValue(labelCounts.get(label))));
            }
            if (query.contains("size(labels(n)) > 1")) {
                coOccurrenceAttempts++;
                if (coOccurrenceFails) {
                    throw new ServiceUnavailableException("co-occurrence scan unavailable");
                }
                if (retryAfterPartialCoOccurrence && coOccurrenceAttempts == 1) {
                    return partialCoOccurrenceResult();
                }
                return coOccurrenceResult();
            }
            if (query.contains("db.schema.nodeTypeProperties")) {
                return listResult();
            }
            if (query.contains("CALL db.relationshipTypes()")) {
                return listResult();
            }
            if (query.contains("SHOW INDEXES")) {
                return listResult(indexRows.toArray(Record[]::new));
            }
            throw new AssertionError("Unexpected query: " + query);
        }

        private Result coOccurrenceResult() {
            return listResult(coOccurrenceRows.stream()
                    .map(row -> flatRecord(row))
                    .toArray(Record[]::new));
        }

        private Result partialCoOccurrenceResult() {
            var first = flatRecord(coOccurrenceRows.getFirst());
            var iterator = new Iterator<Record>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Record next() {
                    if (index++ == 0) {
                        return first;
                    }
                    throw new ServiceUnavailableException("co-occurrence stream interrupted");
                }
            };
            var result = mock(Result.class);
            when(result.stream()).thenAnswer(invocation -> StreamSupport.stream(
                    Spliterators.spliteratorUnknownSize(iterator, 0), false));
            return result;
        }

        private static Record constraintRecord(String name, String type, String entityType,
                List<String> labels, List<String> properties) {
            var nameValue = textValue(name);
            var typeValue = textValue(type);
            var kindValue = textValue(entityType);
            var labelValues = Values.value(labels);
            var propertyValues = Values.value(properties);
            var record = mock(Record.class);
            when(record.get("name")).thenReturn(nameValue);
            when(record.get("type")).thenReturn(typeValue);
            when(record.get("entityType")).thenReturn(kindValue);
            when(record.get("labelsOrTypes")).thenReturn(labelValues);
            when(record.get("properties")).thenReturn(propertyValues);
            return record;
        }

        private static Record indexRecord(String name, String type, String entityType,
                List<String> labels, List<String> properties) {
            var nameValue = textValue(name);
            var typeValue = textValue(type);
            var kindValue = textValue(entityType);
            var labelValues = Values.value(labels);
            var propertyValues = Values.value(properties);
            var stateValue = textValue("ONLINE");
            var readCountValue = longValue(7);
            var optionsValue = Values.NULL;
            var record = mock(Record.class);
            when(record.get("name")).thenReturn(nameValue);
            when(record.get("type")).thenReturn(typeValue);
            when(record.get("entityType")).thenReturn(kindValue);
            when(record.get("labelsOrTypes")).thenReturn(labelValues);
            when(record.get("properties")).thenReturn(propertyValues);
            when(record.get("state")).thenReturn(stateValue);
            when(record.get("readCount")).thenReturn(readCountValue);
            when(record.get("options")).thenReturn(optionsValue);
            return record;
        }

        private static Record flatRecord(CoOccurrence row) {
            var first = textValue(row.first());
            var second = textValue(row.second());
            var count = longValue(row.count());
            var record = mock(Record.class);
            when(record.get("a")).thenReturn(first);
            when(record.get("b")).thenReturn(second);
            when(record.get("cnt")).thenReturn(count);
            return record;
        }
    }

    private record CoOccurrence(String first, String second, long count) {
    }

    private static Result listResult(Record... records) {
        var rows = List.of(records);
        var result = mock(Result.class);
        when(result.list()).thenReturn(rows);
        when(result.stream()).thenAnswer(invocation -> rows.stream());
        return result;
    }

    private static Result singleResult(Record record) {
        var result = mock(Result.class);
        when(result.single()).thenReturn(record);
        return result;
    }

    private static Record record(String key, Value value) {
        var record = mock(Record.class);
        when(record.get(key)).thenReturn(value);
        return record;
    }

    private static Value textValue(String text) {
        var value = mock(Value.class);
        when(value.asString()).thenReturn(text);
        return value;
    }

    private static Value longValue(long number) {
        var value = mock(Value.class);
        when(value.asLong()).thenReturn(number);
        return value;
    }
}
