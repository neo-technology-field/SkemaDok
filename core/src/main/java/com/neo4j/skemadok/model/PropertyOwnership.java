package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Pure property-ownership rules.
 *
 * The property procedure reports a label combination and a property, not an owner. A property
 * already on a member single-label nodes stays on that member. Otherwise it belongs to the most
 * specific member of the combination: smallest population, then exact name.
 *
 * Nullable follows the same split. Only a single-label observation speaks about that label. A
 * combination {@code mandatory} flag never makes one member property non-nullable. This class keeps
 * the collector free of ownership logic and lets tests run without a database.
 */
public final class PropertyOwnership {

    private PropertyOwnership() {
    }

    /**
     * Attributes every observation to exactly one registered label and returns one result
     * per label, name-sorted.
     */
    public static List<CollectedLabel> assign(List<LabelCount> labels,
            List<PropertyObservation> observations) {
        var counts = ModelValidation.indexByName(labels, LabelCount::label, "label");
        var observationsCopy = ModelValidation.copyList(observations, "Property observations");

        for (var observation : observationsCopy) {
            for (var label : observation.labels()) {
                if (!counts.containsKey(label)) {
                    throw new IllegalArgumentException("Unknown label: " + label);
                }
            }
        }

        var singleLabelOwners = singleLabelOwners(observationsCopy);
        var accumulated = new LinkedHashMap<String, Map<String, MutableProperty>>();
        for (var observation : observationsCopy) {
            if (observation.propertyName().isBlank()) {
                continue;
            }
            var owner = ownerOf(observation, singleLabelOwners, counts);
            var property = accumulated
                    .computeIfAbsent(owner, key -> new TreeMap<>())
                    .computeIfAbsent(observation.propertyName(), MutableProperty::new);
            property.types.addAll(observation.types());
            if (observation.labels().size() == 1) {
                property.sawSingleLabel = true;
                property.allSingleMandatory &= observation.mandatory();
            }
        }

        var collected = new ArrayList<CollectedLabel>(counts.size());
        counts.keySet().stream().sorted().forEach(name -> {
            var properties = accumulated.getOrDefault(name, Map.of());
            collected.add(new CollectedLabel(
                    counts.get(name),
                    Properties.of(properties.values().stream().map(MutableProperty::toProperty).toList())));
        });
        return List.copyOf(collected);
    }

    /**
     * Properties that each label shows on its own single-label nodes. Only these claims bind a
     * combination observation to an existing owner.
     */
    private static Map<String, Set<String>> singleLabelOwners(List<PropertyObservation> observations) {
        var owners = new HashMap<String, Set<String>>();
        for (var observation : observations) {
            if (observation.labels().size() == 1 && !observation.propertyName().isBlank()) {
                owners.computeIfAbsent(observation.labels().getFirst(), key -> new HashSet<>())
                        .add(observation.propertyName());
            }
        }
        return owners;
    }

    /**
     * A member that owns the property alone keeps it. Otherwise every combination member is
     * a candidate and the smallest population wins.
     */
    private static String ownerOf(PropertyObservation observation,
            Map<String, Set<String>> singleLabelOwners, Map<String, LabelCount> counts) {
        var candidates = observation.labels().stream()
                .filter(label -> singleLabelOwners.getOrDefault(label, Set.of())
                        .contains(observation.propertyName()))
                .toList();
        if (candidates.isEmpty()) {
            candidates = observation.labels();
        }
        return candidates.stream()
                .min(Comparator
                        .comparingLong((String label) -> counts.get(label).nodeCount())
                        .thenComparing(Comparator.naturalOrder()))
                .orElseThrow();
    }

    /**
     * Accumulates the facts for one owner/property pair while observations are adapted.
     */
    private static final class MutableProperty {

        private final String name;
        private final Set<String> types = new TreeSet<>();
        private boolean sawSingleLabel;
        private boolean allSingleMandatory = true;

        private MutableProperty(String name) {
            this.name = name;
        }

        private Property toProperty() {
            return new Property(
                    name,
                    new PropertyStatistics(
                            List.copyOf(types),
                            !(sawSingleLabel && allSingleMandatory),
                            DistinctCount.unknown()),
                    new Annotations("", ""));
        }
    }
}
