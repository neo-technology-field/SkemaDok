package com.neo4j.skemadok.collector;

import com.neo4j.skemadok.model.ConstraintDefinition;
import com.neo4j.skemadok.model.ConstraintType;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.PropertyType;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.SchemaDocument;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Post-collect drift check. It finds every constraint and property type that the type enums cannot
 * interpret, with its owner.
 *
 * Unknown values stay raw in the document, so the document remains a complete inventory of the
 * server response. This report is a pure function on that document. The collector logs
 * {@link #summary()} at ERROR level when it is not empty. The capture completed but is incomplete
 * downstream. Unknown constraint types are not replayed by the seeder, and affected properties get
 * no distinct value count. A single block is visible without reading parse WARN lines.
 */
record UnrecognisedElementsReport(List<String> items, Optional<ServerVersion> server) {

    static UnrecognisedElementsReport from(SchemaDocument document) {
        var items = new ArrayList<String>();
        for (ConstraintDefinition constraint : document.constraints()) {
            if (!ConstraintType.isRecognised(constraint.type())) {
                items.add("constraint '%s' on %s: type '%s'"
                        .formatted(constraint.name(), constraint.target().names(),
                                constraint.type()));
            }
        }
        for (NodeLabel label : document.nodeLabels()) {
            collectPropertyItems(items, "label '%s'".formatted(label.name()), label.properties());
        }
        for (RelationshipType relationship : document.relationshipTypes()) {
            collectPropertyItems(items,
                    "relationship type '%s'".formatted(relationship.name()),
                    relationship.properties());
        }
        return new UnrecognisedElementsReport(List.copyOf(items),
                ServerVersion.parse(document.database().version()));
    }

    private static void collectPropertyItems(List<String> items, String owner,
            Properties properties) {
        for (Property property : properties) {
            var unknown = property.statistics().types().stream()
                    .filter(type -> !PropertyType.isRecognised(type))
                    .toList();
            if (!unknown.isEmpty()) {
                items.add("%s: property '%s' has type(s) %s"
                        .formatted(owner, property.name(), unknown));
            }
        }
    }

    boolean isEmpty() {
        return items.isEmpty();
    }

    /**
     * Builds the log block for the end of a collect. It holds a headline, one line per unknown
     * element, the server version when readable, and the downstream effect of stored raw values.
     * The collector uses ERROR level because this is a condition, not a crash.
     */
    String summary() {
        var lines = new StringBuilder();
        lines.append("==========================================================================\n");
        lines.append("Collection completed, but ").append(items.size())
                .append(" schema element(s) were NOT recognised and are stored raw:\n");
        for (var item : items) {
            lines.append("  - ").append(item).append('\n');
        }
        server.ifPresent(version -> lines.append("Server reports ").append(version).append(". "));
        lines.append("Unrecognised elements are not interpreted: their constraints\n");
        lines.append("are not replayed by 'seed', and their properties get no distinct-value counts.\n");
        lines.append("Upgrade SkemaDok to a release that knows this Neo4j version.\n");
        lines.append("==========================================================================");
        return lines.toString();
    }
}
