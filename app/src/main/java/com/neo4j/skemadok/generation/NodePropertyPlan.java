package com.neo4j.skemadok.generation;

import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Property;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * The properties that one {@link SeedPlan.NodeCreate} bucket must populate. Both node writers use
 * this plan, so Bolt seeding and Parquet export cannot diverge.
 *
 * Resolution follows the bucket root-to-leaf label chain. The first definition of a property name
 * wins. A HIERARCHY child can redeclare an ancestor property. The ancestor definition, count and
 * owning label apply because the count belongs to that population.
 *
 * Only property resolution lives here. Database writes live in the seeder executor, Parquet
 * conversion in the bulk writer, and cardinality policy in {@link GenerationPlans}.
 */
public final class NodePropertyPlan {

    private final List<Entry> entries;

    private NodePropertyPlan(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    /**
     * Resolves the property entries for {@code chain} in root-to-leaf, declaration order.
     * Labels that are absent from {@code labels} or carry no properties contribute nothing.
     *
     * @param chain the resolved root-to-leaf label chain that defines the property set
     * @param labels every label of the schema, keyed by name
     */
    public static NodePropertyPlan forBucket(List<String> chain, Map<String, NodeLabel> labels) {
        var seen = new HashSet<String>();
        var entries = new ArrayList<Entry>();
        for (var labelName : chain) {
            var label = labels.get(labelName);
            if (label == null) {
                continue;
            }
            for (var property : label.properties()) {
                if (seen.add(property.name())) {
                    entries.add(new Entry(labelName, property));
                }
            }
        }
        return new NodePropertyPlan(entries);
    }

    public List<Entry> entries() {
        return entries;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * One resolved property: the definition to use and the label that owns it. The owning
     * label determines the per-label index the value generator cycles on.
     */
    public record Entry(String owningLabel, Property property) {

        public Entry {
            if (owningLabel == null || property == null) {
                throw new IllegalArgumentException("a resolved property needs an owning label and definition");
            }
        }

        public String name() {
            return property.name();
        }
    }
}
