package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.NodePropertyPlan;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.LabelHierarchy;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Property;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Seedability policy for a current schema document.
 *
 * These errors block seeding or lose data silently:
 * <ul>
 *   <li><b>HIERARCHY chain</b>: every chain ends at an ENTITY. A missing parent, missing or removed
 *       target, TAG root or cycle stops the plan.</li>
 *   <li><b>TAG hosts</b>: every non-removed TAG declares its host entities.</li>
 *   <li><b>TAG properties</b>: a TAG owns no properties. Tag application changes labels only.</li>
 *   <li><b>Constraint scope</b>: uniqueness members belong to the constrained label under root-first
 *       resolution. A member on an inherited or TAG-host property cannot be seeded.</li>
 * </ul>
 *
 * The policy collects all errors before it reports them, so the user can fix the document in one
 * pass.
 */
final class SeedPolicy {

    private final Map<String, NodeLabel> labelsByName;
    private final NodeLabels nodeLabels;

    SeedPolicy(Map<String, NodeLabel> labelsByName) {
        this.labelsByName = labelsByName;
        this.nodeLabels = NodeLabels.of(labelsByName.values());
    }

    private static String buildMessage(List<NodeLabel> orphanTags, List<NodeLabel> propertyTags,
                                       List<String> hierarchyErrors) {
        var sb = new StringBuilder("Schema annotations are incomplete — cannot seed:\n");
        if (!orphanTags.isEmpty()) {
            sb.append("  TAG labels missing taggedEntities:\n");
            for (var tag : orphanTags) {
                sb.append("    - ").append(tag.name())
                        .append(" (").append(tag.statistics().nodeCount()).append(" nodes)");
                var coLabels = tag.statistics().coLabels();
                if (!coLabels.isEmpty()) {
                    sb.append("  co-labels=").append(coLabels);
                }
                sb.append("\n");
            }
        }
        if (!propertyTags.isEmpty()) {
            sb.append("  TAG labels owning properties (tag application is label-only):\n");
            for (var tag : propertyTags) {
                sb.append("    - ").append(tag.name())
                        .append(" (properties: ").append(propertyNames(tag)).append(")\n");
            }
        }
        if (!hierarchyErrors.isEmpty()) {
            sb.append("  HIERARCHY labels with broken extends chain:\n");
            for (var error : hierarchyErrors) {
                sb.append("    - ").append(error).append("\n");
            }
        }
        sb.append("Either populate the missing annotations, or re-classify these labels.");
        return sb.toString();
    }

    private static String propertyNames(NodeLabel tag) {
        return tag.properties().values().stream().map(Property::name)
                .collect(Collectors.joining(", "));
    }

    /**
     * Throws {@link IllegalStateException} with a combined offender list if hierarchy chains,
     * tag annotations or TAG-owned properties are inconsistent. Silent on success.
     */
    void checkSeedability() {
        var hierarchyErrors = invalidHierarchyChains();
        var orphanTags = orphanTags();
        var propertyTags = propertyOwningTags();
        if (hierarchyErrors.isEmpty() && orphanTags.isEmpty() && propertyTags.isEmpty()) {
            return;
        }
        throw new IllegalStateException(buildMessage(orphanTags, propertyTags, hierarchyErrors));
    }

    /**
     * Rejects constraints whose modes neither writer can consume. Property ownership follows
     * the root-first writer plan, not the label declaring a constraint. TAGs own no
     * properties. The seedability check must run first so every hierarchy walk terminates.
     */
    void checkConstraintOwnership(Constraints constraints) {
        var errors = new ArrayList<String>();
        for (var label : labelsByName.values()) {
            if (label.removed()) {
                continue;
            }
            var chain = label.classification().role() == LabelRole.HIERARCHY
                    ? switch (LabelHierarchy.chainOf(nodeLabels, label.name())) {
                        case LabelHierarchy.Chain resolved -> resolved.labels();
                        case LabelHierarchy.Error error -> throw new IllegalStateException(error.message());
                    }
                    : List.of(label.name());
            // Resolve even empty populations: unsupported schemas must also fail dry runs.
            var properties = NodePropertyPlan.forBucket(chain, labelsByName);
            var owned = properties.entries().stream()
                    .filter(entry -> entry.owningLabel().equals(label.name()))
                    .map(NodePropertyPlan.Entry::name).collect(Collectors.toSet());
            var groups = new LinkedHashSet<List<String>>();
            constraints.uniqueForNode(label.name()).forEach(c -> groups.add(c.properties()));
            for (var group : groups) {
                var unsupported = group.stream().filter(member -> !owned.contains(member)).toList();
                if (!unsupported.isEmpty()) {
                    errors.add("label '" + label.name() + "' constraint " + group
                            + " has members not owned by the constrained label: " + unsupported);
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("""
                    Unsupported uniqueness obligations: cannot seed or export:
                      %s
                    Constraints on inherited or TAG-host properties are not supported. Review label classification before seeding.
                    """.formatted(String.join("\n  ", errors)));
        }
    }

    private List<String> invalidHierarchyChains() {
        return labelsByName.values().stream()
                .filter(label -> !label.removed())
                .filter(label -> label.classification().role() == LabelRole.HIERARCHY)
                .map(label -> LabelHierarchy.chainOf(nodeLabels, label.name()))
                .filter(LabelHierarchy.Error.class::isInstance)
                .map(LabelHierarchy.Error.class::cast)
                .map(LabelHierarchy.Error::message)
                .toList();
    }

    private List<NodeLabel> orphanTags() {
        return labelsByName.values().stream()
                .filter(label -> !label.removed())
                .filter(label -> label.classification().role() == LabelRole.TAG)
                .filter(label -> label.classification().taggedEntities().isEmpty())
                .toList();
    }

    private List<NodeLabel> propertyOwningTags() {
        return labelsByName.values().stream()
                .filter(label -> !label.removed())
                .filter(label -> label.classification().role() == LabelRole.TAG)
                .filter(label -> !label.properties().isEmpty())
                .toList();
    }
}
