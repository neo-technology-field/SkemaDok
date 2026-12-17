package com.neo4j.skemadok.generation;

import java.util.Objects;

/**
 * How one property value must vary to satisfy its entity uniqueness and key constraints.
 * <ul>
 *   <li>{@link #NONE}: unconstrained. Cycle within an exact distinct count when one exists. Use one
 *       value per entity otherwise.</li>
 *   <li>{@link #UNIQUE}: individually unique per index. This covers single-property constraints and
 *       the safe fallback for composite groups.</li>
 *   <li>{@link #COMPOSITE_MEMBER}: member of a composite group. The slot comes from the shared
 *       {@link CompositeValueCycle}.</li>
 * </ul>
 *
 * The cycle belongs to {@link Kind#COMPOSITE_MEMBER} only. This is an app-internal plan, not schema
 * document data.
 */
public record GenerationMode(Kind kind, CompositeValueCycle cycle) {

    public enum Kind {
        NONE,
        UNIQUE,
        COMPOSITE_MEMBER
    }

    public static final GenerationMode NONE = new GenerationMode(Kind.NONE, null);
    public static final GenerationMode UNIQUE = new GenerationMode(Kind.UNIQUE, null);

    public GenerationMode {
        if ((kind == Kind.COMPOSITE_MEMBER) != (cycle != null)) {
            throw new IllegalArgumentException("only a COMPOSITE_MEMBER mode carries a cycle");
        }
    }

    /**
     * @param cycle the group traversal this member takes its slot from
     */
    public static GenerationMode compositeMember(CompositeValueCycle cycle) {
        return new GenerationMode(Kind.COMPOSITE_MEMBER, Objects.requireNonNull(cycle, "cycle"));
    }
}
