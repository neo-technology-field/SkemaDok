package com.neo4j.skemadok.merge;

import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.Property;
import com.neo4j.skemadok.model.RelationshipPattern;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.TypeParameter;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Merges a fresh schema snapshot into an annotated current document.
 *
 * <p>Both inputs are current and immutable. The result is a new document. Neither input,
 * including its views and layouts, is modified. Statistics, properties, pattern examples and
 * instances come from the snapshot. Classification, annotations, display settings and the
 * matching property and parameter annotations come from the existing document, including
 * deliberately cleared values. A still-present entity losing an annotated property or
 * annotated parameter slot is refused before any result object is built.
 */
public class SchemaMerger {

    /**
     * @param existing the annotated document held by the user
     * @param incoming the fresh snapshot collected from Neo4j
     * @return a newly built current document
     * @throws MergeConflictException when the snapshot would discard a manual annotation
     */
    public SchemaDocument merge(SchemaDocument existing, SchemaDocument incoming) {
        refuseLostAnnotations(existing, incoming);

        var nodeLabels = mergeNodeLabels(existing.nodeLabels(), incoming.nodeLabels());
        var relationshipTypes = mergeRelationshipTypes(
                existing.relationshipTypes(), incoming.relationshipTypes());

        return new SchemaDocument(
                incoming.capturedAt(),
                existing.lastEditedAt(),
                incoming.database(),
                nodeLabels,
                relationshipTypes,
                incoming.constraints(),
                incoming.indexes(),
                existing.views());
    }

    private NodeLabels mergeNodeLabels(NodeLabels existing, NodeLabels incoming) {
        var values = new ArrayList<NodeLabel>();
        for (var label : incoming) {
            var old = existing.find(label.name());
            values.add(old.map(previous -> mergeLabel(previous, label)).orElse(label));
        }
        for (var old : existing) {
            if (incoming.find(old.name()).isEmpty()) {
                values.add(old.withRemoved(true));
            }
        }
        return NodeLabels.of(values);
    }

    private NodeLabel mergeLabel(NodeLabel existing, NodeLabel incoming) {
        return incoming
                .withClassification(existing.classification())
                .withAnnotations(existing.annotations())
                .withDisplay(existing.display())
                .withProperties(mergeProperties(existing.properties(), incoming.properties()));
    }

    private RelationshipTypes mergeRelationshipTypes(RelationshipTypes existing,
                                                     RelationshipTypes incoming) {
        var values = new ArrayList<RelationshipType>();
        for (var type : incoming) {
            var old = existing.find(type.name());
            values.add(old.map(previous -> mergeRelationshipType(previous, type)).orElse(type));
        }
        for (var old : existing) {
            if (incoming.find(old.name()).isEmpty()) {
                values.add(old.withRemoved(true));
            }
        }
        return RelationshipTypes.of(values);
    }

    private RelationshipType mergeRelationshipType(RelationshipType existing,
                                                   RelationshipType incoming) {
        return incoming
                .withAnnotations(existing.annotations())
                .withDisplay(existing.display())
                .withProperties(mergeProperties(existing.properties(), incoming.properties()))
                .withPattern(mergePattern(existing, incoming));
    }

    /**
     * Takes observed parameters and instances from the snapshot. It keeps the existing annotation for each
     * position that still exists. It does not recreate a missing position because the preflight refuses a
     * merge that would drop an annotated position.
     */
    private RelationshipPattern mergePattern(RelationshipType existing, RelationshipType incoming) {
        var incomingPattern = incoming.pattern();
        var existingPattern = existing.pattern();
        if (incomingPattern == null || existingPattern == null) {
            return incomingPattern;
        }
        var merged = new ArrayList<TypeParameter>();
        for (var parameter : incomingPattern.parameters()) {
            var previous = findPosition(existingPattern, parameter.position());
            merged.add(previous
                    .map(old -> new TypeParameter(parameter.position(), parameter.exampleValues(),
                            old.annotations()))
                    .orElse(parameter));
        }
        return new RelationshipPattern(merged, incomingPattern.instances());
    }

    /**
     * Copies the existing annotation onto each property that still exists. Statistics come
     * from the incoming property, so a fresh count or type list is never held back by an
     * old annotation.
     */
    private Properties mergeProperties(Properties existing, Properties incoming) {
        var merged = new ArrayList<Property>();
        for (var property : incoming) {
            var old = existing.find(property.name());
            merged.add(old.map(previous -> property.withAnnotations(previous.annotations()))
                    .orElse(property));
        }
        return Properties.of(merged);
    }

    /**
     * Builds every conflict before any result object exists. Absent entities are retained
     * whole and are not checked, because their annotations are not being lost.
     */
    private void refuseLostAnnotations(SchemaDocument existing, SchemaDocument incoming) {
        var conflicts = new ArrayList<MergeConflictException.Conflict>();

        for (var oldLabel : existing.nodeLabels()) {
            var newLabel = incoming.nodeLabels().find(oldLabel.name());
            if (newLabel.isPresent()) {
                collectPropertyConflicts("label", oldLabel.name(), oldLabel.properties(),
                        newLabel.get().properties(), conflicts);
            }
        }

        for (var oldType : existing.relationshipTypes()) {
            var newType = incoming.relationshipTypes().find(oldType.name());
            if (newType.isPresent()) {
                collectPropertyConflicts("relationship type", oldType.name(),
                        oldType.properties(), newType.get().properties(), conflicts);
                collectParameterConflicts(oldType, newType.get(), conflicts);
            }
        }

        if (!conflicts.isEmpty()) {
            throw new MergeConflictException(conflicts);
        }
    }

    private void collectPropertyConflicts(String entityKind, String entityName,
                                          Properties existing, Properties incoming,
                                          List<MergeConflictException.Conflict> conflicts) {
        for (var property : existing) {
            if (annotated(property.annotations()) && incoming.find(property.name()).isEmpty()) {
                conflicts.add(MergeConflictException.Conflict.property(
                        entityKind, entityName, property.name()));
            }
        }
    }

    private void collectParameterConflicts(RelationshipType existing, RelationshipType incoming,
                                           List<MergeConflictException.Conflict> conflicts) {
        var existingPattern = existing.pattern();
        if (existingPattern == null) {
            return;
        }
        var incomingPattern = incoming.pattern();
        for (var parameter : existingPattern.parameters()) {
            if (!annotated(parameter)) {
                continue;
            }
            var present = incomingPattern != null
                    && findPosition(incomingPattern, parameter.position()).isPresent();
            if (!present) {
                conflicts.add(MergeConflictException.Conflict.parameter(
                        "relationship type", existing.name(), parameter.position()));
            }
        }
    }

    private static Optional<TypeParameter> findPosition(RelationshipPattern pattern, int position) {
        return pattern.parameters().stream()
                .filter(parameter -> parameter.position() == position)
                .findFirst();
    }

    private static boolean annotated(Annotations annotations) {
        return !annotations.description().isEmpty() || !annotations.dataSource().isEmpty();
    }

    private static boolean annotated(TypeParameter parameter) {
        var annotations = parameter.annotations();
        return !annotations.name().equals("v" + (parameter.position() + 1))
                || !annotations.description().isEmpty();
    }
}
