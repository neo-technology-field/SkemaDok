package com.neo4j.skemadok.merge;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Signals that a merge would discard manual annotations.
 *
 * <p>Annotations are matched by entity name and member identity. When a snapshot drops an
 * annotated property, or a parameterised relationship family loses an annotated slot, the
 * old annotation has no safe destination. The merger refuses the whole merge so the
 * operator can move or clear the annotations first.
 */
public class MergeConflictException extends RuntimeException {

    private final List<Conflict> conflicts;

    public MergeConflictException(List<Conflict> conflicts) {
        super(buildMessage(conflicts));
        this.conflicts = conflicts.stream()
                .sorted(Comparator.comparing(Conflict::entityKind)
                        .thenComparing(Conflict::entityName)
                        .thenComparing(Conflict::propertyName, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Conflict::parameterPosition, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    /**
     * @return every annotated member that has no counterpart on the same entity in the snapshot
     */
    public List<Conflict> conflicts() {
        return conflicts;
    }

    private static String buildMessage(List<Conflict> conflicts) {
        var affected = conflicts.stream()
                .map(Conflict::describe)
                .collect(Collectors.joining("; "));
        return """
                Merge refused: the snapshot drops %d annotated schema member%s, so the existing \
                annotations would be lost. Affected: %s. Move or clear those annotations in the \
                existing file, then merge again."""
                .formatted(conflicts.size(), conflicts.size() == 1 ? "" : "s", affected);
    }

    /**
     * One annotated member that disappeared from its entity between the existing document
     * and the fresh snapshot. A property conflict names the property. A parameter conflict
     * names the position, because a parameter has no stable name until the user gives it one.
     */
    public record Conflict(String entityKind, String entityName, String propertyName,
                           Integer parameterPosition) {

        public static Conflict property(String entityKind, String entityName, String propertyName) {
            return new Conflict(entityKind, entityName, propertyName, null);
        }

        public static Conflict parameter(String entityKind, String entityName, int position) {
            return new Conflict(entityKind, entityName, null, position);
        }

        private String describe() {
            if (parameterPosition != null) {
                return "%s '%s' parameter position %d"
                        .formatted(entityKind, entityName, parameterPosition);
            }
            return "%s '%s' property '%s'".formatted(entityKind, entityName, propertyName);
        }
    }
}
