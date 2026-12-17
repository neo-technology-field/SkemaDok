package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.LabelRole;

import java.util.List;
import java.util.Map;

/**
 * Scaled targets for one seed run.
 *
 * The seeder builds this record without a database. It powers the dry-run table, the cardinality
 * unit tests and the executor.
 *
 * The plan respects {@link com.neo4j.skemadok.model.LabelRole}. ENTITY and HIERARCHY labels create
 * nodes through {@link NodeCreate}. A HIERARCHY chain such as {@code [Person, Employee, Manager]}
 * puts every label on the node. A TAG label creates no nodes. A {@link TagApply} entry marks the
 * first {@code count} host entity nodes with the tag label.
 */
public record SeedPlan(
        List<NodeCreate> nodeCreates,
        List<TagApply> tagApplies,
        List<RelPlan> rels,
        Map<String, List<NodeIdRange>> labelRanges,
        List<SkippedRel> skippedRels,
        List<LabelSummary> labelSummaries,
        List<RelGroup> relGroups) {

    /**
     * Total number of seeded nodes that carry {@code label}: ENTITY pool, HIERARCHY sub-range,
     * or TAG slice, depending on the label's role. Reads from {@link #labelRanges} which the
     * planner populates uniformly for all three roles.
     */
    public long totalForLabel(String label) {
        var ranges = labelRanges.get(label);
        if (ranges == null) {
            return 0L;
        }
        return ranges.stream().mapToLong(NodeIdRange::size).sum();
    }

    /**
     * One bucket of nodes to create. All nodes share one label set and consecutive {@code __seedId}
     * values from {@link #seedIdStart}.
     *
     * @param labels root-to-leaf label chain. Index 0 is the ENTITY root. The last entry is the most
     *              specific HIERARCHY, or the root for a plain bucket
     * @param count number of nodes to create
     * @param seedIdStart first {@code __seedId} value in the bucket
     * @param rangeStartByLabel start of each label full range across the plan, used for the generator
     *                           index
     */
    public record NodeCreate(
            List<String> labels,
            long count,
            long seedIdStart,
            Map<String, Long> rangeStartByLabel) {

        /**
         * Returns the {@code index} to pass to the value generator for properties owned by
         * {@code label}, when generating the {@code position}-th node of this bucket (0-based).
         */
        public long indexForLabel(String label, long position) {
            var start = rangeStartByLabel.get(label);
            if (start == null) {
                throw new IllegalArgumentException("label not in this bucket: " + label);
            }
            return seedIdStart + position - start;
        }
    }

    /**
     * One TAG label to apply on existing entity nodes.
     *
     * @param tagLabel the TAG label name
     * @param hostCounts number of nodes per host ENTITY label. The first {@code n} nodes by
     *                   {@code __seedId} get the tag. The sum equals the scaled TAG count
     * @param hostRangeStart start of each host label {@code __seedId} range. The tag covers
     *                        {@code [start, start + hostCounts.get(host))}
     */
    public record TagApply(
            String tagLabel,
            Map<String, Long> hostCounts,
            Map<String, Long> hostRangeStart) {
    }

    /**
     * One actual relationship type to seed. For grouped/parameterised entries this is unrolled -
     * each {@code instance} (e.g. {@code PROMOTED_2024_Q1}) gets its own {@code RelPlan}.
     */
    public record RelPlan(String relType, String startLabel, String endLabel, long target) {
    }

    /**
     * One relationship that planning could not schedule, recorded so the upfront
     * breakdown can show the user why something is missing rather than silently dropping it.
     *
     * @param relType    the schema relationship type name (group base for parameterised types)
     * @param startLabel representative start label as picked by the planner, or {@code null}
     * @param endLabel   representative end label as picked by the planner, or {@code null}
     * @param reason     human-readable explanation, e.g. {@code "end-side label 'ERZ' has no seeded nodes"}
     */
    public record SkippedRel(String relType, String startLabel, String endLabel, String reason) {
    }

    /**
     * Per-label summary captured at planning time so the reporter can render the NODES table
     * without reaching back into the {@link com.neo4j.skemadok.model.SchemaDocument}. One entry
     * per non-removed label, in schema order.
     *
     * @param name           label name
     * @param role           ENTITY / HIERARCHY / TAG
     * @param count          planned number of nodes carrying this label after scaling
     * @param extendsLabel   the HIERARCHY parent label name, or {@code null} for other roles
     * @param taggedEntities the TAG's host entity labels, or an empty list for other roles
     */
    public record LabelSummary(
            String name,
            LabelRole role,
            long count,
            String extendsLabel,
            List<String> taggedEntities) {
    }

    /**
     * One logical relationship group. A parameterised family folds all instances into one group. A
     * standalone type produces a one-element group.
     *
     * @param logicalType base name for a parameterised group, or the plain type name
     * @param startLabel representative start label shared by every plan in the group
     * @param endLabel representative end label shared by every plan in the group
     * @param totalCount sum of {@code plans.target()}
     * @param parameterised whether {@code plans} are family instances
     * @param plans the relationship plans in the group
     */
    public record RelGroup(
            String logicalType,
            String startLabel,
            String endLabel,
            long totalCount,
            boolean parameterised,
            List<RelPlan> plans) {
    }
}
