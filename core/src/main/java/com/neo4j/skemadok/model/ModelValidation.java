package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Shared construction guards for the immutable model.
 *
 * Identity names cannot be blank. Counts cannot be negative. Collections are copied on construction.
 * Keeping the mechanics here gives each record one rule and gives the typed collections one
 * duplicate policy.
 */
final class ModelValidation {

    private ModelValidation() {
    }

    /**
     * Requires an identity name: non-null, non-blank and preserved exactly, including
     * surrounding whitespace and case. Trimming would silently rename a schema object.
     */
    static String requireName(String value, String noun) {
        Objects.requireNonNull(value, noun + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(noun + " must not be blank");
        }
        return value;
    }

    /**
     * Requires free text. Empty is allowed because migration maps missing legacy text to
     * an empty string, which is still an observed value rather than a guessed one.
     */
    static String requireText(String value, String noun) {
        return Objects.requireNonNull(value, noun + " must not be null");
    }

    /**
     * Requires a count that the database can legitimately report.
     */
    static long requireCount(long value, String noun) {
        if (value < 0) {
            throw new IllegalArgumentException(noun + " must be non-negative: " + value);
        }
        return value;
    }

    /**
     * Integer counterpart for positions, which are bounded by the number of name segments.
     */
    static int requireCount(int value, String noun) {
        if (value < 0) {
            throw new IllegalArgumentException(noun + " must be non-negative: " + value);
        }
        return value;
    }

    /**
     * Copies a list of strings so later edits to the caller's collection cannot leak into
     * an immutable model value.
     */
    static List<String> copyStrings(Collection<String> values, String noun) {
        Objects.requireNonNull(values, noun + " must not be null");
        var copy = new ArrayList<String>(values.size());
        for (var value : values) {
            copy.add(Objects.requireNonNull(value, noun + " must not contain null elements"));
        }
        return List.copyOf(copy);
    }

    /**
     * Copies an ordered list of names, rejecting blanks and duplicates. Order is kept
     * because display, host and composite-member order is user-visible.
     */
    static List<String> copyOrderedNames(Collection<String> values, String noun) {
        var copy = copyStrings(values, noun);
        var seen = new HashSet<String>();
        for (var value : copy) {
            requireName(value, noun);
            if (!seen.add(value)) {
                throw new IllegalArgumentException("Duplicate " + noun + ": " + value);
            }
        }
        return copy;
    }

    /**
     * Copies ordered strings, rejecting duplicates but allowing empty values. Observed
     * parameter examples are evidence, not identities: a valid relationship name can have an
     * empty variable segment, and dropping it would make migration lossy.
     */
    static List<String> copyDistinctStrings(Collection<String> values, String noun) {
        var copy = copyStrings(values, noun);
        var seen = new HashSet<String>();
        for (var value : copy) {
            if (!seen.add(value)) {
                throw new IllegalArgumentException("Duplicate " + noun + ": " + value);
            }
        }
        return copy;
    }

    /**
     * Copies names and sorts them exactly by {@link String#compareTo}. Co-labels and
     * overlap labels are sets of facts, not user-ordered lists.
     */
    static List<String> copySortedNames(Collection<String> values, String noun) {
        var copy = new ArrayList<>(copyOrderedNames(values, noun));
        copy.sort(String::compareTo);
        return List.copyOf(copy);
    }

    /**
     * Copies any typed collection, rejecting null elements.
     */
    static <T> List<T> copyList(Collection<T> values, String noun) {
        Objects.requireNonNull(values, noun + " must not be null");
        var copy = new ArrayList<T>(values.size());
        for (var value : values) {
            copy.add(Objects.requireNonNull(value, noun + " must not contain null elements"));
        }
        return List.copyOf(copy);
    }

    /**
     * Indexes domain objects by their identity name. Duplicate identities are rejected
     * before insertion so the message names the collision rather than leaving map
     * construction to an arbitrary winner.
     */
    static <T> Map<String, T> indexByName(Collection<T> values, Function<T, String> nameOf, String noun) {
        Objects.requireNonNull(values, noun + " values must not be null");
        var byName = new LinkedHashMap<String, T>();
        for (var value : values) {
            Objects.requireNonNull(value, noun + " values must not contain null");
            var name = nameOf.apply(value);
            if (byName.putIfAbsent(name, value) != null) {
                throw new IllegalArgumentException("Duplicate " + noun + ": " + name);
            }
        }
        return Map.copyOf(byName);
    }

    /**
     * The single immutable, name-sorted list every typed collection iterates.
     */
    static <T> List<T> sortedValues(Map<String, T> byName) {
        var sorted = new ArrayList<T>(byName.size());
        byName.keySet().stream().sorted().forEach(name -> sorted.add(byName.get(name)));
        return List.copyOf(sorted);
    }

    /**
     * Looks up a required member. A missing name is a programming error in a caller that
     * already knows the schema, hence an exception rather than an empty result.
     */
    static <T> T getOrThrow(Map<String, T> byName, String name, String noun) {
        var value = name == null ? null : byName.get(name);
        if (value == null) {
            throw new IllegalArgumentException("Unknown " + noun + ": " + name);
        }
        return value;
    }
}
