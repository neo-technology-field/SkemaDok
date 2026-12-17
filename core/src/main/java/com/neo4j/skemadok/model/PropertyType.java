package com.neo4j.skemadok.model;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The Cypher value type of a property, across server dialects.
 *
 * Neo4j reports types as shorthand names such as {@code String} and {@code StringArray}, or as
 * modern descriptors such as {@code STRING NOT NULL}. Parsing into this closed set gives consumers
 * one spelling. A new type is one edit, and the compiler flags a missing switch case.
 */
public enum PropertyType {

    STRING("STRING", "String"),
    LONG("INTEGER", "Long", "Integer", "Int"),
    DOUBLE("FLOAT", "Double", "Float"),
    BOOLEAN("BOOLEAN", "Boolean"),
    DATE("DATE", "Date"),
    DATE_TIME("ZONED DATETIME", "DateTime", "ZonedDateTime"),
    LOCAL_DATE_TIME("LOCAL DATETIME", "LocalDateTime"),
    TIME("ZONED TIME", "Time"),
    LOCAL_TIME("LOCAL TIME", "LocalTime"),
    DURATION("DURATION", "Duration"),
    POINT("POINT", "Point");

    private static final Logger log = LoggerFactory.getLogger(PropertyType.class);
    private static final Pattern LIST_TYPE = Pattern.compile("^LIST<(.+)>$");
    private static final Map<String, PropertyType> BY_TOKEN = Arrays.stream(values())
            .flatMap(t -> Arrays.stream(concat(t.modernToken, t.legacyName, t.legacyAliases))
                    .map(token -> Map.entry(token, t)))
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    private final String modernToken;
    private final String legacyName;
    private final String[] legacyAliases;

    PropertyType(String modernToken, String legacyName, String... legacyAliases) {
        this.modernToken = modernToken;
        this.legacyName = legacyName;
        this.legacyAliases = legacyAliases;
    }

    private static String[] concat(String modern, String legacy, String[] aliases) {
        var all = new String[2 + aliases.length];
        all[0] = modern;
        all[1] = legacy;
        System.arraycopy(aliases, 0, all, 2, aliases.length);
        return all;
    }

    /**
     * Parses a raw Cypher type-name string in either dialect. Empty when unrecognised (e.g. a
     * future Neo4j type this enum doesn't list yet): logged so drift is caught immediately
     * instead of silently falling through to a wrong default.
     */
    public static Optional<Parsed> parse(String rawType) {
        var parsed = parseQuietly(rawType);
        if (parsed.isEmpty()) {
            log.warn("Unrecognized Cypher property type '{}'", rawType);
        }
        return parsed;
    }

    /**
     * Returns true when {@code rawType} has a known spelling. The drift report uses this silent check
     * because {@link #parse} warns when it first sees the string.
     */
    public static boolean isRecognised(String rawType) {
        return rawType != null && parseQuietly(rawType).isPresent();
    }

    private static Optional<Parsed> parseQuietly(String rawType) {
        var trimmed = rawType.endsWith(" NOT NULL")
                ? rawType.substring(0, rawType.length() - " NOT NULL".length())
                : rawType;
        var listMatch = LIST_TYPE.matcher(trimmed);
        if (listMatch.matches()) {
            return parseQuietly(listMatch.group(1)).map(p -> new Parsed(p.base(), true));
        }
        if (trimmed.endsWith("Array")) {
            var scalarToken = trimmed.substring(0, trimmed.length() - "Array".length());
            var base = BY_TOKEN.get(scalarToken);
            if (base != null) {
                return Optional.of(new Parsed(base, true));
            }
        }
        var base = BY_TOKEN.get(trimmed);
        return base == null ? Optional.empty() : Optional.of(new Parsed(base, false));
    }

    /**
     * The legacy shorthand name for rawType, or rawType itself if unrecognised.
     */
    public static String legacyNameOf(String rawType) {
        return parse(rawType).map(Parsed::legacyName).orElse(rawType);
    }

    /**
     * Whether rawType describes a list (array) of some base type.
     */
    public static boolean isArray(String rawType) {
        return parse(rawType).map(Parsed::array).orElse(false);
    }

    /**
     * The non-array base type for rawType, or empty if unrecognised or an array.
     */
    public static Optional<PropertyType> scalarOf(String rawType) {
        return parse(rawType).filter(parsed -> !parsed.array()).map(Parsed::base);
    }

    /**
     * Maps and sorts a collection of raw Cypher type-name strings to their legacy shorthand.
     */
    public static List<String> legacyNamesOf(Collection<String> rawTypes) {
        return rawTypes.stream().map(PropertyType::legacyNameOf).sorted().toList();
    }

    /**
     * Base type plus whether the raw string described a list (array) of that type.
     */
    public record Parsed(PropertyType base, boolean array) {

        public String legacyName() {
            return array ? base.legacyName + "Array" : base.legacyName;
        }
    }
}
