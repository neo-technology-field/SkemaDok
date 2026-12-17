package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.LabelRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Renders the upfront seed plan before any write. One INFO message carries the NODES, RELATIONSHIPS
 * and SUMMARY sections, so the user can verify the counts before a long run.
 *
 * The reporter reads only the {@link SeedPlan} and {@link SeedOptions}. The planner puts every
 * rendered fact on the plan, so the reporter never reads the schema document.
 */
final class PlanReporter {

    private static final Logger log = LoggerFactory.getLogger(PlanReporter.class);

    private final SeedPlan plan;
    private final SeedOptions options;

    PlanReporter(SeedPlan plan, SeedOptions options) {
        this.plan = plan;
        this.options = options;
    }
    private static void renderRelGroup(StringBuilder sb, SeedPlan.RelGroup group) {
        if (group.parameterised() && group.plans().size() > 1) {
            sb.append(String.format("  %-36s %,12d across %,d instances    %s -> %s%n",
                    group.logicalType() + "_{...}",
                    group.totalCount(), group.plans().size(),
                    group.startLabel(), group.endLabel()));
        } else {
            sb.append(String.format("  %-36s %,12d                         %s -> %s%n",
                    group.logicalType(), group.totalCount(),
                    group.startLabel(), group.endLabel()));
        }
    }

    /**
     * Emits the breakdown as a single multi-line INFO log entry.
     */
    void logBreakdown() {
        var nl = System.lineSeparator();
        var sb = new StringBuilder();
        sb.append("Seed plan (scale=").append(options.scale())
                .append(", database=").append(options.database());
        if (options.dryRun()) {
            sb.append(", DRY RUN");
        }
        sb.append("):").append(nl).append(nl);

        renderNodes(sb, nl);
        sb.append(nl);
        renderRelationships(sb, nl);
        sb.append(nl);
        renderSummary(sb, nl);

        log.info("{}", sb);
    }

    /**
     * One row per non-removed label. HIERARCHY rows show {@code (extends X)}. TAG rows
     * show {@code (tags [hosts])}.
     */
    private void renderNodes(StringBuilder sb, String nl) {
        sb.append("NODES").append(nl);
        for (var summary : plan.labelSummaries()) {
            sb.append(String.format("  %-30s %-10s %,12d",
                    summary.name(), summary.role(), summary.count()));
            if (summary.role() == LabelRole.HIERARCHY) {
                sb.append("   (extends ").append(summary.extendsLabel()).append(")");
            } else if (summary.role() == LabelRole.TAG) {
                sb.append("   (tags ").append(summary.taggedEntities()).append(")");
            }
            sb.append(nl);
        }
    }

    /**
     * One row per logical relationship group. Skipped relationships come after the planned ones, so the
     * user can see which relationships could not be planned.
     */
    private void renderRelationships(StringBuilder sb, String nl) {
        sb.append("RELATIONSHIPS").append(nl);
        for (var group : plan.relGroups()) {
            renderRelGroup(sb, group);
        }
        for (var skipped : plan.skippedRels()) {
            sb.append(String.format("  %-36s   SKIPPED: %s%n", skipped.relType(), skipped.reason()));
        }
    }

    /**
     * Footer counts so the user can cross-check the breakdown against the schema and against
     * post-seed {@code MATCH (n) RETURN labels(n), count(*)} queries.
     */
    private void renderSummary(StringBuilder sb, String nl) {
        sb.append("SUMMARY").append(nl);
        long nodeCreatesTotal = plan.nodeCreates().stream().mapToLong(SeedPlan.NodeCreate::count).sum();
        long tagsAppliedTotal = plan.tagApplies().stream()
                .mapToLong(t -> t.hostCounts().values().stream().mapToLong(Long::longValue).sum())
                .sum();
        long relsTotal = plan.rels().stream().mapToLong(SeedPlan.RelPlan::target).sum();

        sb.append(String.format("  Labels in schema      : %d (%d ENTITY/HIERARCHY buckets, %d TAG applications)%n",
                plan.labelSummaries().size(), plan.nodeCreates().size(), plan.tagApplies().size()));
        sb.append(String.format("  Nodes to create       : %,d%n", nodeCreatesTotal));
        sb.append(String.format("  Tag labellings        : %,d%n", tagsAppliedTotal));
        sb.append(String.format("  Relationships planned : %,d (%d logical types, %d skipped)%n",
                relsTotal, plan.relGroups().size(), plan.skippedRels().size()));
    }
}
