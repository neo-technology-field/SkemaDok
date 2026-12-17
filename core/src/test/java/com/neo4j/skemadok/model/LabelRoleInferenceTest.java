package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for role derivation from label co-occurrence. No Neo4j connection
 * required: the inputs are typed evidence values built from hand-written counts.
 */
class LabelRoleInferenceTest {

    private static final Annotations NO_TEXT = new Annotations("", "");

    private static NodeLabels infer(Collection<String> labels,
            Map<String, Long> totals, Map<String, Long> multiCounts,
            Map<String, Map<String, Long>> pairs, Set<String> withProperties) {
        var evidence = new java.util.ArrayList<LabelEvidence>();
        for (var label : labels) {
            var labelPairs = new java.util.ArrayList<LabelOverlap>();
            pairs.getOrDefault(label, Map.of()).forEach((other, count) ->
                    labelPairs.add(new LabelOverlap(other, count)));
            var overlaps = LabelOverlaps.of(labelPairs);
            var statistics = new LabelStatistics(totals.getOrDefault(label, 0L),
                    overlaps.values().stream().map(LabelOverlap::label).toList());
            evidence.add(new LabelEvidence(
                    label,
                    statistics,
                    withProperties.contains(label) ? Properties.of(List.of(property())) : Properties.empty(),
                    multiCounts.getOrDefault(label, 0L),
                    overlaps));
        }
        return LabelRoleInference.infer(LabelEvidenceSet.of(evidence));
    }

    /** Symmetric pair-count builder: both directions get the count. */
    private static Map<String, Map<String, Long>> pairs(Object... fromToCount) {
        var pairs = new HashMap<String, Map<String, Long>>();
        for (int i = 0; i < fromToCount.length; i += 3) {
            var a = (String) fromToCount[i];
            var b = (String) fromToCount[i + 1];
            var count = (Long) fromToCount[i + 2];
            pairs.computeIfAbsent(a, key -> new HashMap<>()).put(b, count);
            pairs.computeIfAbsent(b, key -> new HashMap<>()).put(a, count);
        }
        return pairs;
    }

    // entities 

    @Test
    void labelWithStandaloneNodesIsEntity() {
        var labels = infer(List.of("Base"), Map.of("Base", 10L), Map.of("Base", 3L),
                pairs(), Set.of());

        var base = labels.get("Base");
        assertEquals(LabelRole.ENTITY, base.classification().role());
        assertNull(base.classification().parent());
        assertTrue(base.classification().taggedEntities().isEmpty());
    }

    @Test
    void labelWithoutNodesIsEntity() {
        // Token-store residue: never a hostless tag.
        var labels = infer(List.of("Phantom"), Map.of("Phantom", 0L), Map.of(),
                pairs(), Set.of());

        assertEquals(LabelRole.ENTITY, labels.get("Phantom").classification().role());
    }

    @Test
    void m04ZeroPopulationLabelWithoutOverlapsRemainsPresentAndIsInferredEntity() {
        var labels = infer(List.of("Phantom"), Map.of("Phantom", 0L), Map.of(),
                pairs(), Set.of());

        assertEquals(1, labels.size());
        assertEquals(0L, labels.get("Phantom").statistics().nodeCount());
        assertEquals(LabelRole.ENTITY, labels.get("Phantom").classification().role());
    }

    @Test
    void standalonePropertylessLabelIsStillEntity() {
        // Standalone nodes force entity status — a tag needs a host to ride on.
        var labels = infer(List.of("Flag"), Map.of("Flag", 5L), Map.of(),
                pairs(), Set.of());

        assertEquals(LabelRole.ENTITY, labels.get("Flag").classification().role());
    }

    @Test
    void propertyOwningLabelWithoutGeneralisationHeadsItsOwnFamily() {
        var labels = infer(List.of("Root", "Leaf"), Map.of("Root", 50L, "Leaf", 50L),
                Map.of("Root", 50L, "Leaf", 25L),
                pairs("Root", "Leaf", 25L), Set.of("Root", "Leaf"));

        assertEquals(LabelRole.ENTITY, labels.get("Root").classification().role());
        assertEquals(LabelRole.ENTITY, labels.get("Leaf").classification().role());
    }

    // hierarchy 

    @Test
    void propertyOwningSpecialisationIsHierarchy() {
        // Every Detail node also carries Base; only some Base nodes carry Detail.
        var labels = infer(List.of("Base", "Detail"), Map.of("Base", 100L, "Detail", 10L),
                Map.of("Base", 10L, "Detail", 10L),
                pairs("Base", "Detail", 10L), Set.of("Base", "Detail"));

        assertEquals(LabelRole.ENTITY, labels.get("Base").classification().role());
        var detail = labels.get("Detail").classification();
        assertEquals(LabelRole.HIERARCHY, detail.role());
        assertEquals("Base", detail.parent());
    }

    @Test
    void containmentBelowThresholdIsNoRelation() {
        var labels = infer(List.of("Base", "Detail"), Map.of("Base", 100L, "Detail", 100L),
                Map.of("Base", 97L, "Detail", 97L),
                pairs("Base", "Detail", 97L), Set.of("Base", "Detail"));

        assertEquals(LabelRole.ENTITY, labels.get("Base").classification().role());
        assertEquals(LabelRole.ENTITY, labels.get("Detail").classification().role());
    }

    @Test
    void strongestGeneralisationWinsAsParent() {
        var labels = infer(List.of("Base", "Other", "Detail"),
                Map.of("Base", 1000L, "Other", 1000L, "Detail", 100L),
                Map.of("Base", 99L, "Other", 100L, "Detail", 100L),
                pairs("Base", "Detail", 99L, "Other", "Detail", 100L),
                Set.of("Base", "Other", "Detail"));

        assertEquals("Other", labels.get("Detail").classification().parent());
    }

    @Test
    void containmentTiePicksTheTightestParent() {
        var labels = infer(List.of("Wide", "Narrow", "Detail"),
                Map.of("Wide", 1000L, "Narrow", 200L, "Detail", 100L),
                Map.of("Wide", 200L, "Narrow", 200L, "Detail", 100L),
                pairs("Wide", "Narrow", 200L, "Wide", "Detail", 100L, "Narrow", "Detail", 100L),
                Set.of("Wide", "Narrow", "Detail"));

        assertEquals("Narrow", labels.get("Detail").classification().parent());
        assertEquals("Wide", labels.get("Narrow").classification().parent());
    }

    @Test
    void tagGeneralisationIsIgnoredAndChildHeadsItsOwnFamily() {
        var labels = infer(List.of("Base", "Marker", "Detail"),
                Map.of("Base", 100L, "Marker", 20L, "Detail", 10L),
                Map.of("Base", 10L, "Marker", 20L, "Detail", 10L),
                pairs("Base", "Marker", 10L, "Marker", "Detail", 10L),
                Set.of("Base", "Detail"));

        assertEquals(LabelRole.ENTITY, labels.get("Base").classification().role());
        assertEquals(LabelRole.ENTITY, labels.get("Detail").classification().role());
        assertEquals(LabelRole.TAG, labels.get("Marker").classification().role());
        assertEquals(List.of("Base", "Detail"),
                labels.get("Marker").classification().taggedEntities());
    }

    // always-together groups 

    @Test
    void alwaysTogetherLabelsCollapseToOneEntity() {
        var labels = infer(List.of("Left", "Right"), Map.of("Left", 10L, "Right", 10L),
                Map.of("Left", 10L, "Right", 10L),
                pairs("Left", "Right", 10L), Set.of("Left"));

        assertEquals(LabelRole.ENTITY, labels.get("Left").classification().role());
        assertEquals(LabelRole.TAG, labels.get("Right").classification().role());
        assertEquals(List.of("Left"), labels.get("Right").classification().taggedEntities());
    }

    @Test
    void alwaysTogetherGroupPrefersPropertyOwnerAsRepresentative() {
        var labels = infer(List.of("Left", "Right"), Map.of("Left", 10L, "Right", 10L),
                Map.of("Left", 10L, "Right", 10L),
                pairs("Left", "Right", 10L), Set.of("Right"));

        assertEquals(LabelRole.ENTITY, labels.get("Right").classification().role());
        assertEquals(LabelRole.TAG, labels.get("Left").classification().role());
        assertEquals(List.of("Right"), labels.get("Left").classification().taggedEntities());
    }

    @Test
    void alwaysTogetherMemberWithPropertiesExtendsTheRepresentative() {
        var labels = infer(List.of("Left", "Right"), Map.of("Left", 10L, "Right", 10L),
                Map.of("Left", 10L, "Right", 10L),
                pairs("Left", "Right", 10L), Set.of("Left", "Right"));

        assertEquals(LabelRole.ENTITY, labels.get("Left").classification().role());
        assertEquals(LabelRole.HIERARCHY, labels.get("Right").classification().role());
        assertEquals("Left", labels.get("Right").classification().parent());
    }

    // tags and hosts 

    @Test
    void propertylessSpecialisationIsTagOnItsEntity() {
        var labels = infer(List.of("Base", "Marker"), Map.of("Base", 100L, "Marker", 10L),
                Map.of("Base", 10L, "Marker", 10L),
                pairs("Base", "Marker", 10L), Set.of("Base"));

        assertEquals(LabelRole.TAG, labels.get("Marker").classification().role());
        assertEquals(List.of("Base"), labels.get("Marker").classification().taggedEntities());
    }

    @Test
    void tagHostsAreAllEntitiesOnTheSameNodes() {
        var labels = infer(List.of("One", "Two", "Marker"),
                Map.of("One", 50L, "Two", 50L, "Marker", 20L),
                Map.of("One", 10L, "Two", 10L, "Marker", 20L),
                pairs("One", "Marker", 10L, "Two", "Marker", 10L),
                Set.of("One", "Two"));

        assertEquals(LabelRole.ENTITY, labels.get("One").classification().role());
        assertEquals(LabelRole.ENTITY, labels.get("Two").classification().role());
        assertEquals(List.of("One", "Two"),
                labels.get("Marker").classification().taggedEntities());
    }

    @Test
    void tagOnHierarchyOnlyResolvesToTheChainRoot() {
        var labels = infer(List.of("Base", "Detail", "Marker"),
                Map.of("Base", 100L, "Detail", 10L, "Marker", 5L),
                Map.of("Base", 10L, "Detail", 10L, "Marker", 5L),
                pairs("Base", "Detail", 10L, "Detail", "Marker", 5L),
                Set.of("Base", "Detail"));

        assertEquals(LabelRole.HIERARCHY, labels.get("Detail").classification().role());
        assertEquals(LabelRole.TAG, labels.get("Marker").classification().role());
        assertEquals(List.of("Base"), labels.get("Marker").classification().taggedEntities());
    }

    @Test
    void neighbourhoodWithoutEntityGetsAnAnchor() {
        var labels = infer(List.of("Alpha", "Beta"), Map.of("Alpha", 10L, "Beta", 8L),
                Map.of("Alpha", 10L, "Beta", 8L),
                pairs("Alpha", "Beta", 6L), Set.of());

        assertEquals(LabelRole.ENTITY, labels.get("Alpha").classification().role());
        assertEquals(LabelRole.TAG, labels.get("Beta").classification().role());
        assertEquals(List.of("Alpha"), labels.get("Beta").classification().taggedEntities());
    }

    @Test
    void inferredLabelsHaveDefaultAnnotationsDisplayAndRemovedState() {
        var labels = infer(List.of("Person"), Map.of("Person", 1L), Map.of(),
                pairs(), Set.of());

        var label = labels.get("Person");
        assertEquals(NO_TEXT, label.annotations());
        assertNull(label.display().colour());
        assertTrue(label.display().properties().isEmpty());
        assertFalse(label.removed());
    }

    // the guarantee 

    @Test
    void everyTagHasAHostAndEveryChainEndsAtAnEntity() {
        var labels = infer(
                List.of("Root", "Mid", "Leaf", "Marker", "Sibling", "TwinA", "TwinB", "Flag"),
                Map.of("Root", 1000L, "Mid", 500L, "Leaf", 100L, "Marker", 200L,
                        "Sibling", 90L, "TwinA", 40L, "TwinB", 40L, "Flag", 7L),
                Map.of("Root", 600L, "Mid", 500L, "Leaf", 100L, "Marker", 200L,
                        "Sibling", 90L, "TwinA", 40L, "TwinB", 40L),
                pairs(
                        "Root", "Mid", 500L,
                        "Mid", "Leaf", 100L,
                        "Root", "Sibling", 90L,
                        "Mid", "Marker", 90L,
                        "Root", "Marker", 100L,
                        "TwinA", "TwinB", 40L),
                Set.of("Root", "Mid", "Leaf", "Sibling"));

        for (var label : labels) {
            var classification = label.classification();
            if (classification.role() == LabelRole.TAG) {
                assertFalse(classification.taggedEntities().isEmpty(),
                        label.name() + " must have at least one host");
            }
            if (classification.role() == LabelRole.HIERARCHY) {
                var result = LabelHierarchy.chainOf(labels, label.name());
                assertInstanceOf(LabelHierarchy.Chain.class, result,
                        label.name() + " chain must end at an entity");
            }
        }
    }

    private static Property property() {
        return new Property("value",
                new PropertyStatistics(List.of("String"), true, DistinctCount.unknown()),
                NO_TEXT);
    }
}
