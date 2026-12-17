package com.neo4j.skemadok.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Derives each label role from label co-occurrence.
 *
 * The inference reads temporary {@link LabelEvidenceSet} data and returns the final label set. It
 * keeps the collected statistics objects.
 * <ul>
 *   <li>When almost every node of A also has B, and not the reverse, A is more specific than B.
 *       This direction shows the family structure under either modelling style.</li>
 *   <li>Labels that always appear together describe one population. One becomes the entity and the
 *       rest become tags on it.</li>
 *   <li>A label that owns properties and specialises another becomes HIERARCHY with a parent. A
 *       property-less label becomes a TAG on the labels with it.</li>
 * </ul>
 *
 * The output always gives every TAG a host and ends every HIERARCHY chain at an ENTITY. A
 * neighbourhood with no entity promotes its most populous label as the anchor.
 */
public final class LabelRoleInference {

    /**
     * A label counts as a specialisation of another when at least this fraction of its
     * nodes also carry the other label. Kept below 1.0 to tolerate a few nodes drifting
     * from the pattern.
     */
    private static final double CONTAINMENT_THRESHOLD = 0.98;

    private LabelRoleInference() {
    }

    /**
     * Infers roles for every label in {@code evidence} and builds the current label set with
     * default annotations and display settings.
     */
    public static NodeLabels infer(LabelEvidenceSet evidence) {
        var mutualRepresentatives = mutualRepresentatives(evidence);
        var generalParents = generalParents(evidence);

        // A parent always has strictly more nodes than its specialisations, so assigning from the most populous label down guarantees every parent is decided before its children are classified.
        var order = evidence.values().stream()
                .sorted(Comparator
                        .comparingLong((LabelEvidence label) -> label.statistics().nodeCount())
                        .reversed()
                        .thenComparing(LabelEvidence::label))
                .toList();

        var classifications = new LinkedHashMap<String, LabelClassification>();
        for (var label : order) {
            classifications.put(label.label(), classify(label, evidence,
                    mutualRepresentatives, generalParents, classifications));
        }
        resolveTagHosts(classifications, evidence);

        return NodeLabels.of(evidence.values().stream()
                .map(label -> new NodeLabel(
                        label.label(),
                        label.statistics(),
                        label.properties(),
                        classifications.get(label.label()),
                        new Annotations("", ""),
                        new LabelDisplay(null, List.of()),
                        false))
                .toList());
    }

    private static LabelClassification classify(LabelEvidence label, LabelEvidenceSet evidence,
            Map<String, String> mutualRepresentatives, Map<String, Set<String>> generalParents,
            Map<String, LabelClassification> classifications) {

        if (label.statistics().nodeCount() == 0L) {
            // The label exists in the token store but has no nodes; keeping it an entity means it can never surface as a hostless tag.
            return entity();
        }
        var representative = mutualRepresentatives.get(label.label());
        if (representative != null) {
            // Always appears together with its group, so the group is one node population: the representative carries it, property-owning members extend it, the rest tag it.
            if (representative.equals(label.label())) {
                return entity();
            }
            return label.properties().isEmpty() ? tag() : hierarchy(representative);
        }
        if (label.standaloneNodes() > 0L) {
            // Some nodes carry this label and nothing else — it describes a thing of its own, properties or not.
            return entity();
        }
        if (label.properties().isEmpty()) {
            // Never stands alone and owns nothing — a marker on other labels' nodes; its hosts are resolved once all roles are known.
            return tag();
        }
        // Owns properties and only ever appears as part of something larger: a specialisation of whichever of its generalisations is not itself a tag. With none available it heads its own family even though it never appears alone.
        var parents = generalParents.getOrDefault(label.label(), Set.of()).stream()
                .filter(parent -> {
                    var parentRole = classifications.get(parent);
                    return parentRole != null && parentRole.role() != LabelRole.TAG;
                })
                .toList();
        if (parents.isEmpty()) {
            return entity();
        }
        return hierarchy(primaryParent(label, parents, evidence));
    }

    /**
     * The strongest generalisation of {@code label}: the parent that covers the largest share of its
     * nodes. Ties pick the smallest population, then the name. The tightest generalisation becomes the
     * direct parent. Wider ones become its ancestors.
     */
    private static String primaryParent(LabelEvidence label, List<String> parents,
            LabelEvidenceSet evidence) {
        var sorted = new ArrayList<>(parents);
        sorted.sort(Comparator
                .comparingDouble((String parent) -> label.containmentOf(parent))
                .reversed()
                .thenComparingLong((String parent) -> evidence.get(parent).statistics().nodeCount())
                .thenComparing(Comparator.naturalOrder()));
        return sorted.getFirst();
    }

    /**
     * Groups labels that always appear together. Each covers almost all nodes of the other. The group
     * representative is the first property owner, then the most populous, then the alphabetically first
     * name. Only non-trivial groups appear. Every member maps to its representative.
     */
    private static Map<String, String> mutualRepresentatives(LabelEvidenceSet evidence) {
        var groups = new HashMap<String, String>();
        for (var label : evidence.values()) {
            groups.put(label.label(), label.label());
        }
        for (var label : evidence.values()) {
            var a = label.label();
            for (var b : label.statistics().coLabels()) {
                if (a.compareTo(b) < 0
                        && label.containmentOf(b) >= CONTAINMENT_THRESHOLD
                        && evidence.get(b).containmentOf(a) >= CONTAINMENT_THRESHOLD) {
                    union(groups, a, b);
                }
            }
        }
        var membersByGroup = new HashMap<String, List<String>>();
        for (var label : evidence.values()) {
            membersByGroup.computeIfAbsent(find(groups, label.label()), group -> new ArrayList<>())
                    .add(label.label());
        }
        var representatives = new HashMap<String, String>();
        for (var members : membersByGroup.values()) {
            if (members.size() < 2) {
                continue;
            }
            var representative = members.stream()
                    .sorted(Comparator
                            .comparing((String member) -> !evidence.get(member).properties().isEmpty())
                            .reversed()
                            .thenComparing(Comparator
                                    .comparingLong((String member) ->
                                            evidence.get(member).statistics().nodeCount())
                                    .reversed())
                            .thenComparing(Comparator.naturalOrder()))
                    .findFirst().orElseThrow();
            for (var member : members) {
                representatives.put(member, representative);
            }
        }
        return representatives;
    }

    /**
     * For each label, the labels that almost all its nodes also carry, without the reverse relation.
     * These are its generalisations. Always-together partners fail the asymmetric test because both
     * directions pass the threshold.
     */
    private static Map<String, Set<String>> generalParents(LabelEvidenceSet evidence) {
        var parents = new HashMap<String, Set<String>>();
        for (var label : evidence.values()) {
            for (var general : label.statistics().coLabels()) {
                if (isSpecialisationOf(label, evidence.get(general))) {
                    parents.computeIfAbsent(label.label(), key -> new TreeSet<>()).add(general);
                }
            }
        }
        return parents;
    }

    private static boolean isSpecialisationOf(LabelEvidence label, LabelEvidence general) {
        return label.containmentOf(general.label()) >= CONTAINMENT_THRESHOLD
                && general.containmentOf(label.label()) < CONTAINMENT_THRESHOLD;
    }

    /**
     * Gives every tag its host list: the entity labels found on the same nodes, nearest
     * first. Runs after the anchor promotion so no tag can be left hostless.
     */
    private static void resolveTagHosts(Map<String, LabelClassification> classifications,
            LabelEvidenceSet evidence) {
        promoteAnchorWhereNeeded(classifications, evidence);
        for (var entry : classifications.entrySet()) {
            if (entry.getValue().role() == LabelRole.TAG) {
                entry.setValue(new LabelClassification(LabelRole.TAG, null,
                        nearestEntities(entry.getKey(), classifications, evidence)));
            }
        }
    }

    /**
     * A tag with no entity in its neighbourhood cannot be seeded. The inference promotes the most
     * populous label of that neighbourhood to entity and uses it as the group anchor. Ties use name.
     */
    private static void promoteAnchorWhereNeeded(Map<String, LabelClassification> classifications,
            LabelEvidenceSet evidence) {
        var handled = new HashSet<String>();
        for (var label : classifications.keySet()) {
            if (classifications.get(label).role() != LabelRole.TAG || handled.contains(label)) {
                continue;
            }
            var neighbourhood = coOccurrenceComponent(label, evidence);
            handled.addAll(neighbourhood);
            var hasEntity = neighbourhood.stream()
                    .anyMatch(member -> classifications.get(member).role() == LabelRole.ENTITY);
            if (hasEntity) {
                continue;
            }
            var anchor = neighbourhood.stream()
                    .sorted(Comparator
                            .comparingLong((String member) ->
                                    evidence.get(member).statistics().nodeCount())
                            .reversed()
                            .thenComparing(Comparator.naturalOrder()))
                    .findFirst().orElseThrow();
            classifications.put(anchor, entity());
        }
    }

    private static Set<String> coOccurrenceComponent(String label, LabelEvidenceSet evidence) {
        var component = new LinkedHashSet<String>();
        var queue = new ArrayDeque<String>();
        component.add(label);
        queue.add(label);
        while (!queue.isEmpty()) {
            for (var neighbour : evidence.get(queue.poll()).statistics().coLabels()) {
                if (component.add(neighbour)) {
                    queue.add(neighbour);
                }
            }
        }
        return component;
    }

    /**
     * The entity labels nearest to {@code label} through co-occurrence: its own
     * co-labels when any of them is an entity, otherwise entities one step further out.
     * Non-entity co-labels are skipped rather than listed as hosts: the seeder applies
     * tags to entity pools only.
     */
    private static List<String> nearestEntities(String label,
            Map<String, LabelClassification> classifications, LabelEvidenceSet evidence) {
        var visited = new HashSet<String>();
        visited.add(label);
        var current = List.of(label);
        while (!current.isEmpty()) {
            var entities = current.stream()
                    .filter(candidate -> classifications.get(candidate).role() == LabelRole.ENTITY)
                    .sorted()
                    .toList();
            if (!entities.isEmpty()) {
                return entities;
            }
            var next = new LinkedHashSet<String>();
            for (var candidate : current) {
                for (var neighbour : evidence.get(candidate).statistics().coLabels()) {
                    if (visited.add(neighbour)) {
                        next.add(neighbour);
                    }
                }
            }
            current = List.copyOf(next);
        }
        // Unreachable: the anchor promotion guarantees an entity in every tag's neighbourhood.
        return List.of();
    }

    private static LabelClassification entity() {
        return new LabelClassification(LabelRole.ENTITY, null, List.of());
    }

    private static LabelClassification hierarchy(String extendsLabel) {
        return new LabelClassification(LabelRole.HIERARCHY, extendsLabel, List.of());
    }

    private static LabelClassification tag() {
        return new LabelClassification(LabelRole.TAG, null, List.of());
    }

    private static void union(Map<String, String> groups, String a, String b) {
        var rootA = find(groups, a);
        var rootB = find(groups, b);
        if (!rootA.equals(rootB)) {
            groups.put(rootA, rootB);
        }
    }

    private static String find(Map<String, String> groups, String label) {
        var root = label;
        while (!groups.get(root).equals(root)) {
            root = groups.get(root);
        }
        return root;
    }
}
