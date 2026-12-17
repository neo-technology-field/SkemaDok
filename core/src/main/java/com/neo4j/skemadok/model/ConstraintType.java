package com.neo4j.skemadok.model;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The kind of a schema constraint, across Neo4j server dialects.
 *
 * Neo4j reports constraint types as 4.x/5.x names such as {@code UNIQUENESS} and
 * {@code RELATIONSHIP_UNIQUENESS}. Since Cypher 25 it uses names such as
 * {@code NODE_PROPERTY_UNIQUENESS}. Parsing into this closed set gives consumers one spelling.
 * A new spelling is one edit, and the compiler flags a missing switch case.
 *
 * Constants use the modern token and name the entity kind. A node lookup cannot match a
 * relationship constraint with the same name.
 */
public enum ConstraintType {

    NODE_PROPERTY_UNIQUENESS("UNIQUENESS", "NODE_UNIQUENESS"),
    RELATIONSHIP_PROPERTY_UNIQUENESS("RELATIONSHIP_UNIQUENESS", "REL_UNIQUENESS"),
    NODE_KEY,
    RELATIONSHIP_KEY("REL_KEY"),
    NODE_PROPERTY_EXISTENCE("NODE_EXISTENCE"),
    RELATIONSHIP_PROPERTY_EXISTENCE("REL_EXISTENCE"),
    NODE_PROPERTY_TYPE,
    RELATIONSHIP_PROPERTY_TYPE,
    NODE_LABEL_EXISTENCE,
    RELATIONSHIP_SOURCE_LABEL,
    RELATIONSHIP_TARGET_LABEL;

    private static final Logger log = LoggerFactory.getLogger(ConstraintType.class);
    private static final Map<String, ConstraintType> BY_TOKEN =
            Arrays.stream(values())
            .flatMap(t -> Arrays.stream(t.tokens())
                    .map(token -> Map.entry(token, t))
            )
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

    private final String[] legacyAliases;

    ConstraintType(String... legacyAliases) {
        this.legacyAliases = legacyAliases;
    }

    private String[] tokens() {
        var tokens = new String[1 + legacyAliases.length];
        tokens[0] = name();
        System.arraycopy(legacyAliases, 0, tokens, 1, legacyAliases.length);
        return tokens;
    }

    /**
     * Parses a raw constraint-type string in any dialect, case-insensitively. Empty when
     * null, blank, or unrecognised: unrecognised values are logged so drift (a future
     * Neo4j renaming) is caught immediately instead of silently falling through.
     */
    public static Optional<ConstraintType> parse(String rawType) {
        var kind = parseQuietly(rawType);
        if (kind.isEmpty() && rawType != null && !rawType.isBlank()) {
            log.warn("Unrecognized constraint type '{}'", rawType);
        }
        return kind;
    }

    /**
     * Returns true when {@code rawType} has a known spelling. The drift report uses this silent check
     * because {@link #parse} warns when it first sees the string.
     */
    public static boolean isRecognised(String rawType) {
        return parseQuietly(rawType).isPresent();
    }

    private static Optional<ConstraintType> parseQuietly(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return Optional.empty();
        }
        var type = BY_TOKEN.get(rawType.trim().toUpperCase(Locale.ROOT));
        return type == null ? Optional.empty() : Optional.of(type);
    }

    /**
     * Returns the canonical modern spelling for {@code rawType}, or the input when unknown. The
     * collector stores this value. JSON stays identical across server versions and unknown types stay
     * intact.
     */
    public static String normalise(String rawType) {
        return parse(rawType).map(Enum::name).orElse(rawType);
    }
}
