package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.NodeIdRange;
import com.neo4j.skemadok.generation.Scaling;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.LabelHierarchy;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.SchemaDocument;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Single-use planner that turns a schema document and a scale into a {@link SeedPlan}.
 *
 * Construction indexes the labels. {@link #plan()} runs seedability checks, allocation, tag planning and
 * relationship planning. The planner keeps its accumulators as fields so the helpers do not need
 * out-parameters.
 */
final class SeedPlanner {

    private static final Logger log = LoggerFactory.getLogger(SeedPlanner.class);

    private final SchemaDocument schema;
    private final double scale;
    private final Map<String, NodeLabel> labelsByName;

    private final List<SeedPlan.NodeCreate> nodeCreates = new ArrayList<>();
    private final Map<String, List<NodeIdRange>> labelRanges = new LinkedHashMap<>();
    private final List<SeedPlan.SkippedRel> skippedRels = new ArrayList<>();

    SeedPlanner(SchemaDocument schema, double scale) {
        this.schema = schema;
        this.scale = scale;
        this.labelsByName = indexLabels(schema.nodeLabels());
    }

    @NonNull
    static Map<String, RelationshipType> relationshipTypesByName(List<RelationshipType> types) {
        var map = new HashMap<String, RelationshipType>(types.size() * 2);
        for (var type : types) {
            map.put(type.name(), type);
            if (type.parameterised()) {
                for (var instance : type.pattern().instances()) {
                    map.putIfAbsent(instance, type);
                }
            }
        }
        return map;
    }

    /**
     * Splits {@code total} across hosts in proportion to their scaled sizes. The final host absorbs the
     * rounding residual, so the shares always sum to {@code total}.
     */
    private static Map<String, Long> splitProportionally(long total,
                                                         Map<String, Long> hostScaled,
                                                         long totalHostSize) {
        var result = new LinkedHashMap<String, Long>();
        long allocated = 0;
        var hostList = new ArrayList<>(hostScaled.keySet());
        for (var i = 0; i < hostList.size(); i++) {
            var host = hostList.get(i);
            var hostSize = hostScaled.get(host);
            long share = (i == hostList.size() - 1)
                    ? total - allocated
                    : Math.round((double) total * hostSize / totalHostSize);
            share = Math.min(share, hostSize);
            share = Math.max(share, 0);
            result.put(host, share);
            allocated += share;
        }
        return result;
    }

    private static String representativeLabel(List<String> labels) {
        if (labels == null || labels.isEmpty()) {
            return null;
        }
        return labels.getFirst();
    }

    /**
     * Sums a list of half-open intervals, returning the number of {@code __seedId} values
     * covered. Used for pool sizes, matrix partitioning and per-cell relationship counts.
     */
    private static long totalRangeSize(List<NodeIdRange> ranges) {
        if (ranges == null) {
            return 0L;
        }
        return ranges.stream().mapToLong(NodeIdRange::size).sum();
    }

    private static Map<String, NodeLabel> indexLabels(NodeLabels labels) {
        var map = new LinkedHashMap<String, NodeLabel>(labels.size() * 2);
        for (var label : labels) {
            map.put(label.name(), label);
        }
        return map;
    }

    /**
     * Runs the full planning pipeline. Throws {@link IllegalStateException} via
     * {@link SeedPolicy} when the annotations are inconsistent. The caller surfaces
     * that message and exits non-zero before any database or filesystem side effect.
     */
    SeedPlan plan() {
        var policy = new SeedPolicy(labelsByName);
        policy.checkSeedability();
        policy.checkConstraintOwnership(schema.constraints());

        var seedIdStart = 0L;
        for (var label : schema.nodeLabels()) {
            if (label.removed()) {
                continue;
            }
            if (label.classification().role() != LabelRole.ENTITY) {
                continue;
            }
            var rootScaled = Scaling.scaledNodeCount(label.statistics().nodeCount(), scale);
            if (rootScaled <= 0) {
                continue;
            }
            allocate(label.name(), new LinkedHashMap<>(), rootScaled, seedIdStart);
            seedIdStart += rootScaled;
        }

        var tagApplies = planTagApplies();
        var rels = planRels();

        var labelSummaries = buildLabelSummaries();
        var relGroups = buildRelGroups(rels);

        return new SeedPlan(
                List.copyOf(nodeCreates),
                List.copyOf(tagApplies),
                List.copyOf(rels),
                Map.copyOf(labelRanges),
                List.copyOf(skippedRels),
                List.copyOf(labelSummaries),
                List.copyOf(relGroups));
    }

    /**
     * Builds one {@link SeedPlan.LabelSummary} per non-removed label, in schema order. The
     * reporter renders the NODES table directly from these.
     */
    private List<SeedPlan.LabelSummary> buildLabelSummaries() {
        var summaries = new ArrayList<SeedPlan.LabelSummary>();
        for (var label : schema.nodeLabels()) {
            if (label.removed()) {
                continue;
            }
            summaries.add(new SeedPlan.LabelSummary(
                    label.name(),
                    label.classification().role(),
                    totalForLabel(label.name()),
                    label.classification().parent(),
                    List.copyOf(label.classification().taggedEntities())));
        }
        return summaries;
    }

    /**
     * Groups relationship plans by logical type, start and end so the reporter and executor
     * iterate one entry per logical type. Parameterised families fold their instances into
     * one group. Standalone types produce one group per type.
     */
    private List<SeedPlan.RelGroup> buildRelGroups(List<SeedPlan.RelPlan> relPlans) {
        var typesByName = relationshipTypesByName(schema.relationshipTypes().values());
        var bucketed = new LinkedHashMap<GroupKey, List<SeedPlan.RelPlan>>();
        var parameterised = new HashMap<GroupKey, Boolean>();
        for (var relPlan : relPlans) {
            var type = typesByName.get(relPlan.relType());
            var isParameterised = type != null && type.parameterised();
            var logicalType = isParameterised ? type.name() : relPlan.relType();
            var key = new GroupKey(logicalType, relPlan.startLabel(), relPlan.endLabel());
            bucketed.computeIfAbsent(key, ignored -> new ArrayList<>()).add(relPlan);
            parameterised.putIfAbsent(key, isParameterised);
        }
        var groups = new ArrayList<SeedPlan.RelGroup>(bucketed.size());
        for (var entry : bucketed.entrySet()) {
            var key = entry.getKey();
            var plans = entry.getValue();
            var totalCount = plans.stream().mapToLong(SeedPlan.RelPlan::target).sum();
            groups.add(new SeedPlan.RelGroup(
                    key.logicalType(), key.startLabel(), key.endLabel(),
                    totalCount, parameterised.get(key), List.copyOf(plans)));
        }
        return groups;
    }

    private long totalForLabel(String label) {
        return totalRangeSize(labelRanges.get(label));
    }

    /**
     * Recurses into every HIERARCHY child of the chain tail. It takes each child scaled count
     * from the parent allotment deepest-first and emits one {@link SeedPlan.NodeCreate} bucket per
     * concrete label combination.
     */
    private void allocate(String labelName,
                          Map<String, Long> rangeStartByLabel,
                          long scaledForLabel,
                          long seedIdStart) {
        var chain = switch (LabelHierarchy.chainOf(schema.nodeLabels(), labelName)) {
            case LabelHierarchy.Chain resolved -> resolved.labels();
            case LabelHierarchy.Error error -> throw new IllegalStateException(error.message());
        };
        var label = chain.getLast();
        var localStarts = new LinkedHashMap<>(rangeStartByLabel);
        localStarts.put(label, seedIdStart);
        labelRanges.computeIfAbsent(label, ignored -> new ArrayList<>())
                .add(new NodeIdRange(seedIdStart, seedIdStart + scaledForLabel));

        var childScaled = scaledChildrenOf(label);
        long childrenSum = childScaled.values().stream().mapToLong(Long::longValue).sum();
        if (childrenSum > scaledForLabel) {
            log.warn("HIERARCHY children of '{}' sum to {} but parent total is {}; clamping plain remainder to 0",
                    label, childrenSum, scaledForLabel);
        }
        var plain = Math.max(0L, scaledForLabel - childrenSum);

        var pos = seedIdStart;
        for (var entry : childScaled.entrySet()) {
            var childCount = entry.getValue();
            if (childCount <= 0) {
                continue;
            }
            allocate(entry.getKey(), localStarts, childCount, pos);
            pos += childCount;
        }
        if (plain > 0) {
            nodeCreates.add(new SeedPlan.NodeCreate(
                    List.copyOf(chain), plain, pos, Map.copyOf(localStarts)));
        }
    }

    /**
     * Returns the scaled count of every non-removed HIERARCHY label whose parent is
     * {@code parent}. Order matches the document's label list so bucket emission is
     * deterministic.
     */
    private Map<String, Long> scaledChildrenOf(String parent) {
        var result = new LinkedHashMap<String, Long>();
        for (var label : labelsByName.values()) {
            if (label.removed()) {
                continue;
            }
            if (label.classification().role() != LabelRole.HIERARCHY) {
                continue;
            }
            if (!parent.equals(label.classification().parent())) {
                continue;
            }
            result.put(label.name(),
                    Scaling.scaledNodeCount(label.statistics().nodeCount(), scale));
        }
        return result;
    }

    /**
     * Walks every TAG-role label and produces one {@link SeedPlan.TagApply} per tag that has
     * a non-empty proportional split across its hosts. Also appends the resulting
     * {@code __seedId} slice to {@link #labelRanges} so relationship sampling on the TAG
     * label picks join keys from exactly the tagged subset.
     */
    private List<SeedPlan.TagApply> planTagApplies() {
        var tagApplies = new ArrayList<SeedPlan.TagApply>();
        for (var label : schema.nodeLabels()) {
            if (label.removed()) {
                continue;
            }
            if (label.classification().role() != LabelRole.TAG) {
                continue;
            }
            var scaledTag = Scaling.scaledNodeCount(label.statistics().nodeCount(), scale);
            if (scaledTag <= 0) {
                continue;
            }
            var hostCounts = computeHostCounts(label, scaledTag);
            if (hostCounts.isEmpty()) {
                continue;
            }
            var hostStarts = recordTagRanges(label.name(), hostCounts);
            tagApplies.add(new SeedPlan.TagApply(label.name(),
                    Map.copyOf(hostCounts), Map.copyOf(hostStarts)));
        }
        return tagApplies;
    }

    /**
     * Records a {@code [start, start + hostCount)} slice under the tag label for each host
     * the tag covers. The returned map is the {@code hostRangeStart} block stored on the
     * resulting {@link SeedPlan.TagApply}.
     */
    private Map<String, Long> recordTagRanges(String tagLabel, Map<String, Long> hostCounts) {
        var hostStarts = new LinkedHashMap<String, Long>();
        for (var entry : hostCounts.entrySet()) {
            var hostRanges = labelRanges.get(entry.getKey());
            if (hostRanges == null || hostRanges.isEmpty()) {
                continue;
            }
            var firstStart = hostRanges.getFirst().startInclusive();
            hostStarts.put(entry.getKey(), firstStart);
            labelRanges.computeIfAbsent(tagLabel, ignored -> new ArrayList<>())
                    .add(new NodeIdRange(firstStart, firstStart + entry.getValue()));
        }
        return hostStarts;
    }

    /**
     * Distributes the scaled tag count across the tag's valid ENTITY hosts proportionally
     * to each host's scaled size. Hosts that are unknown, removed, non-ENTITY or empty are
     * dropped with a warning. An empty result means no usable host remains.
     */
    private Map<String, Long> computeHostCounts(NodeLabel tag, long scaledTagCount) {
        var hosts = tag.classification().taggedEntities();
        if (hosts.isEmpty()) {
            return Map.of();
        }
        var validHostScaled = collectValidHosts(tag, hosts);
        if (validHostScaled.isEmpty()) {
            return Map.of();
        }
        long totalHostSize = validHostScaled.values().stream().mapToLong(Long::longValue).sum();
        return splitProportionally(Math.min(scaledTagCount, totalHostSize), validHostScaled, totalHostSize);
    }

    /**
     * Filters hosts to the ones that exist, are non-removed ENTITY labels and have a
     * positive scaled count. Logs a warning for every host dropped so the user can spot
     * mis-annotated tags.
     */
    private Map<String, Long> collectValidHosts(NodeLabel tag, List<String> hosts) {
        var result = new LinkedHashMap<String, Long>();
        for (var host : hosts) {
            var hostInfo = labelsByName.get(host);
            if (hostInfo == null || hostInfo.removed()) {
                log.warn("TAG '{}' references unknown or removed host '{}'; skipping host",
                        tag.name(), host);
                continue;
            }
            if (hostInfo.classification().role() != LabelRole.ENTITY) {
                log.warn("TAG '{}' references non-ENTITY host '{}' (role={}); skipping host",
                        tag.name(), host, hostInfo.classification().role());
                continue;
            }
            var hostScaled = Scaling.scaledNodeCount(hostInfo.statistics().nodeCount(), scale);
            if (hostScaled <= 0) {
                continue;
            }
            result.put(host, hostScaled);
        }
        return result;
    }

    /**
     * Walks every relationship type and unrolls parameterised families into one {@link SeedPlan.RelPlan}
     * per instance. Each plan is capped at the start and end pool capacity. A relationship that cannot
     * be planned becomes a skipped entry with its reason.
     */
    private List<SeedPlan.RelPlan> planRels() {
        var rels = new ArrayList<SeedPlan.RelPlan>();
        for (var rel : schema.relationshipTypes()) {
            if (rel.removed()) {
                continue;
            }
            var instances = rel.parameterised()
                    ? rel.pattern().instances()
                    : List.of(rel.name());
            var perInstanceScale = scale / instances.size();
            for (var connection : rel.statistics().connections()) {
                planConnection(rel.name(), instances, perInstanceScale,
                        connection.startLabels(), connection.endLabels(), connection.count(), rels);
            }
        }
        return rels;
    }

    /**
     * Plans or skips one connection. It picks the representative start and end label and reads each
     * pool size from {@code labelRanges}. The target caps at the pair capacity, and each instance gets
     * one plan.
     */
    private void planConnection(String typeName,
                                List<String> instances,
                                double perInstanceScale,
                                List<String> startLabels,
                                List<String> endLabels,
                                long sourceCount,
                                List<SeedPlan.RelPlan> output) {
        var startLabel = representativeLabel(startLabels);
        var endLabel = representativeLabel(endLabels);
        if (startLabel == null || endLabel == null) {
            skippedRels.add(new SeedPlan.SkippedRel(typeName, startLabel, endLabel,
                    "connection has no usable representative label"));
            return;
        }
        var startPool = totalRangeSize(labelRanges.get(startLabel));
        var endPool = totalRangeSize(labelRanges.get(endLabel));
        if (startPool == 0 || endPool == 0) {
            var missing = startPool == 0 ? startLabel : endLabel;
            var side = startPool == 0 ? "start" : "end";
            skippedRels.add(new SeedPlan.SkippedRel(typeName, startLabel, endLabel,
                    side + "-side label '" + missing + "' has no seeded nodes"));
            return;
        }
        var capacity = Scaling.saturatingMultiply(startPool, endPool);
        for (var instance : instances) {
            var target = Math.min(Scaling.scaledRelCount(sourceCount, perInstanceScale), capacity);
            if (target == 0) {
                continue;
            }
            output.add(new SeedPlan.RelPlan(instance, startLabel, endLabel, target));
        }
    }

    private record GroupKey(String logicalType, String startLabel, String endLabel) {
    }
}
