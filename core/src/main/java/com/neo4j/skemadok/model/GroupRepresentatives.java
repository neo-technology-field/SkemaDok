package com.neo4j.skemadok.model;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Selects representative type names for a parameterised group.
 *
 * <p>For each variable slot with fewer than ten values, the method picks one representative per
 * value. Those values can carry different properties or connectivity. When no slot qualifies, the
 * method uses the first three names in alphabetical order.
 */
public final class GroupRepresentatives {

    private GroupRepresentatives() {
    }

    /**
     * Selects representative member names for one group.
     *
     * @param actualBase  stable prefix, for example {@code COMP_HAS_COSTS_FOR_PROD}
     * @param memberNames sorted type names in this segment-count bucket
     * @return an unmodifiable set that keeps the selection order
     */
    public static Set<String> select(String actualBase, List<String> memberNames) {

        int baseSegCount = actualBase.split("_").length;
        int varCount = memberNames.isEmpty() ? 0
                : memberNames.getFirst().split("_").length - baseSegCount;

        var representatives = new LinkedHashSet<String>();

        for (int slot = 0; slot < varCount; slot++) {
            final int segIdx = baseSegCount + slot;
            var distinctValues = memberNames.stream()
                    .filter(name -> name.split("_").length > segIdx)
                    .map(name -> name.split("_")[segIdx])
                    .distinct()
                    .toList();

            if (distinctValues.size() < 10) {
                for (var value : distinctValues) {
                    memberNames.stream()
                            .filter(name -> name.split("_").length > segIdx
                                    && name.split("_")[segIdx].equals(value))
                            .findFirst()
                            .ifPresent(representatives::add);
                }
            }
        }

        if (representatives.isEmpty()) {
            memberNames.stream().limit(3).forEach(representatives::add);
        }

        return Collections.unmodifiableSet(new LinkedHashSet<>(representatives));
    }
}
