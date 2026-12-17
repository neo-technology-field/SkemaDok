package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.LabelEvidence;
import com.neo4j.skemadok.model.LabelEvidenceSet;
import com.neo4j.skemadok.model.LabelOverlap;
import com.neo4j.skemadok.model.LabelOverlaps;
import com.neo4j.skemadok.model.LabelStatistics;
import com.neo4j.skemadok.model.Properties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Accumulates one co-occurrence scan into typed per-label evidence.
 *
 * The builder has a short life. One managed read callback creates it, fills it and builds an
 * immutable evidence set. A managed transaction can retry. A retry must not inherit partial counts
 * or mistake the first attempt rows for duplicates. Private mutable state makes that guarantee
 * structural.
 *
 * Each registered label owns its total, properties and overlap map. The evidence comes from the
 * same objects that receive the rows.
 */
public final class LabelCollectionBuilder {

    private final Map<String, MutableLabel> labels = new LinkedHashMap<>();

    /**
     * Registers one label with its attributed properties. Call this before any scan row because a row
     * can name either side of a pair.
     */
    public void registerLabel(String name, long nodeCount, Properties properties) {
        Objects.requireNonNull(name, "Label name must not be null");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Label name must not be blank");
        }
        Objects.requireNonNull(properties, "Label properties must not be null");
        if (labels.putIfAbsent(name, new MutableLabel(name, nodeCount, properties)) != null) {
            throw new IllegalArgumentException("Duplicate label registration: " + name);
        }
    }

    /**
     * Records how many of a label's nodes carry at least one further label. A diagonal row is
     * observed at most once per collection, including an observed zero.
     */
    public void addMultiLabelNodes(String name, long count) {
        label(name).assignMultiLabelCount(count);
    }

    /**
     * Records nodes carrying both labels. Both directions are updated together so the evidence
     * cannot become asymmetric through the order rows arrived in.
     */
    public void addOverlap(String first, String second, long count) {
        var firstLabel = label(first);
        var secondLabel = label(second);
        firstLabel.addOverlap(secondLabel, count);
        secondLabel.addOverlap(firstLabel, count);
    }

    /**
     * Builds immutable statistics and evidence. A missing multi-label total means zero and a
     * label without overlaps gets an empty collection.
     */
    public LabelEvidenceSet buildEvidence() {
        var evidence = new ArrayList<LabelEvidence>(labels.size());
        labels.values().forEach(label -> evidence.add(label.toEvidence()));
        return LabelEvidenceSet.of(evidence);
    }

    private MutableLabel label(String name) {
        var label = labels.get(name);
        if (label == null) {
            throw new IllegalArgumentException("Unknown label: " + name);
        }
        return label;
    }

    /**
     * One label's mutable accumulation. All mutation stays behind the builder's methods.
     */
    private static final class MutableLabel {

        private final String name;
        private final long nodeCount;
        private final Properties properties;
        private final Map<String, Long> overlaps = new LinkedHashMap<>();
        private Long multiLabelCount;

        private MutableLabel(String name, long nodeCount, Properties properties) {
            if (nodeCount < 0) {
                throw new IllegalArgumentException("Negative node count for label " + name);
            }
            this.name = name;
            this.nodeCount = nodeCount;
            this.properties = properties;
        }

        private void assignMultiLabelCount(long count) {
            if (count < 0) {
                throw new IllegalArgumentException(
                        "Negative multi-label count for label " + name);
            }
            if (multiLabelCount != null) {
                throw new IllegalArgumentException("Duplicate multi-label row for label " + name);
            }
            multiLabelCount = count;
        }

        private void addOverlap(MutableLabel other, long count) {
            if (other.name.equals(name)) {
                throw new IllegalArgumentException("A label cannot overlap itself: " + name);
            }
            if (count < 0) {
                throw new IllegalArgumentException(
                        "Negative overlap count for %s and %s".formatted(name, other.name));
            }
            if (overlaps.putIfAbsent(other.name, count) != null) {
                throw new IllegalArgumentException("Duplicate overlap for %s and %s"
                        .formatted(name, other.name));
            }
        }

        private LabelEvidence toEvidence() {
            List<LabelOverlap> pairs = new ArrayList<>(overlaps.size());
            overlaps.forEach((other, count) -> pairs.add(new LabelOverlap(other, count)));
            var overlapSet = LabelOverlaps.of(pairs);
            var statistics = new LabelStatistics(nodeCount,
                    overlapSet.values().stream().map(LabelOverlap::label).toList());
            return new LabelEvidence(name, statistics, properties,
                    multiLabelCount == null ? 0L : multiLabelCount, overlapSet);
        }
    }
}
