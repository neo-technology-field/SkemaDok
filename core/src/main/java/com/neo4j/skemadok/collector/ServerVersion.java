package com.neo4j.skemadok.collector;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The Neo4j server version from {@code dbms.components()}, parsed for comparison.
 *
 * Neo4j uses two numbering schemes: {@code X.Y.Z} such as 5.26.4, and the calendar form
 * {@code YYYY.MM.P} since 2025.01. Both parse into an int triple. A calendar version is greater
 * than any {@code X.Y.Z} version, so comparison works across schemes.
 *
 * The exact reported spelling stays in {@link #toString()}. Calendar versions keep zero padding,
 * and messages echo the server form. An unparseable string gives an empty result. Callers then
 * omit the version instead of guessing.
 */
record ServerVersion(String raw, int major, int minor, int patch) implements Comparable<ServerVersion> {

    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+).*");

    /**
     * Parses a raw version string. Trailing vendor suffixes after the third component are
     * kept in {@link #toString()} but ignored for comparison ({@code 5.26.4+ea} compares
     * as 5.26.4).
     */
    static Optional<ServerVersion> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        var trimmed = raw.trim();
        var matcher = VERSION.matcher(trimmed);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new ServerVersion(trimmed,
                Integer.parseInt(matcher.group(1)),
                Integer.parseInt(matcher.group(2)),
                Integer.parseInt(matcher.group(3))));
    }

    @Override
    public int compareTo(ServerVersion other) {
        var c = Integer.compare(major, other.major);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(minor, other.minor);
        if (c != 0) {
            return c;
        }
        return Integer.compare(patch, other.patch);
    }

    @Override
    public String toString() {
        return raw;
    }
}
