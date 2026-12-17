package com.neo4j.skemadok.generation;

/**
 * One member slot in the shared traversal of a composite uniqueness or key group.
 *
 * One member leads: the one with the largest captured count, with property name as tie-break. The
 * leader takes the least-significant slot, {@code index % leadingCount}. Each later member adds its
 * mixed-radix digit, {@code index / stride}, to that slot and reduces it modulo its own count.
 * Strides use the member order.
 *
 * For a run no larger than the product of member counts, the tuples stay unique. Each member also
 * realises {@code min(rows, memberCount)} values, including incomplete combinations. The ordinal is
 * a traversal slot, not a customer value. The generator maps it to a synthetic property value.
 */
public record CompositeValueCycle(long leadingCount, long memberCount, long stride, boolean leading) {

    public CompositeValueCycle {
        if (leadingCount < 1 || memberCount < 1) {
            throw new IllegalArgumentException(
                    "composite cycle counts must be positive: leading=" + leadingCount
                            + ", member=" + memberCount);
        }
        if (!leading && stride < 1) {
            throw new IllegalArgumentException("non-leading composite member needs a positive stride");
        }
    }

    /**
     * The member whose count leads the traversal: its count fixes the row-to-slot mapping
     * every other member of the group is shifted against.
     */
    public static CompositeValueCycle leading(long memberCount) {
        return new CompositeValueCycle(memberCount, memberCount, 0L, true);
    }

    /**
     * @param leadingCount the leading member count
     * @param memberCount this member distinct-value count
     * @param stride leading count multiplied by the counts of the members before this one
     */
    public static CompositeValueCycle member(long leadingCount, long memberCount, long stride) {
        return new CompositeValueCycle(leadingCount, memberCount, stride, false);
    }

    /**
     * The slot this member occupies for the given row. Always in {@code [0, memberCount)}:
     * both reductions happen before any addition, and the addition itself subtracts the
     * modulus rather than letting the sum overflow.
     */
    public long ordinal(long index) {
        var leaderSlot = Math.floorMod(index, leadingCount);
        if (leading) {
            return leaderSlot;
        }
        var offset = leaderSlot % memberCount;
        var shift = Math.floorMod(Math.floorDiv(index, stride), memberCount);
        if (offset == 0L) {
            return shift;
        }
        var headroom = memberCount - offset;
        return shift >= headroom ? shift - headroom : offset + shift;
    }
}
