package com.neo4j.skemadok.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Resolves a label's HIERARCHY chain to the ENTITY root.
 *
 * The resolved chain is root-first. A broken chain returns the diagnostic text that the
 * seedability check reports. The rules are pure and need no database.
 */
public final class LabelHierarchy {

    private LabelHierarchy() {
    }

    /**
     * Resolves the parent chain for {@code name}. Returns a root-first label list when the
     * chain ends at an ENTITY label, or an error that describes the broken chain.
     */
    public static Result chainOf(NodeLabels labels, String name) {
        var current = labels.find(name).orElse(null);
        if (current == null || current.removed()) {
            return new Error("HIERARCHY label '" + name + "' does not exist or is removed");
        }
        var visited = new LinkedHashSet<String>();
        while (true) {
            if (!visited.add(current.name())) {
                return new Error("HIERARCHY label '" + name + "' has a cycle in its extends chain: "
                        + String.join(" -> ", visited) + " -> " + current.name());
            }
            if (current.classification().role() == LabelRole.ENTITY) {
                var chain = new ArrayList<>(visited);
                Collections.reverse(chain);
                return new Chain(chain);
            }
            if (current.classification().role() == LabelRole.TAG) {
                return new Error("HIERARCHY label '" + name
                        + "' extends chain ends at TAG label '" + current.name()
                        + "'; expected an ENTITY root");
            }
            var parentName = current.classification().parent();
            if (parentName == null) {
                return new Error("HIERARCHY label '" + current.name()
                        + "' has no 'extends' target (encountered while resolving '"
                        + name + "')");
            }
            var parent = labels.find(parentName).orElse(null);
            if (parent == null || parent.removed()) {
                return new Error("HIERARCHY label '" + current.name() + "' extends '" + parentName
                        + "' which does not exist or is removed");
            }
            current = parent;
        }
    }

    /** Root-first resolved chain or the diagnostic text for a broken chain. */
    public sealed interface Result permits Chain, Error {
    }

    /** A chain that terminates at an ENTITY label, root first. */
    public record Chain(List<String> labels) implements Result {
        public Chain {
            labels = List.copyOf(labels);
        }
    }

    /** A broken chain and the message to show the user. */
    public record Error(String message) implements Result {
        public Error {
            if (message == null) {
                throw new IllegalArgumentException("error message must not be null");
            }
        }
    }
}
