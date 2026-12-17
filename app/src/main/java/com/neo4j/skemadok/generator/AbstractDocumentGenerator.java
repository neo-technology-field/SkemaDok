package com.neo4j.skemadok.generator;

import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.model.ViewDefinition;
import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Base class for all document generators.
 *
 * <p>Provides shared utilities and a template-method preview used by the text formats.
 * HTML and DOCX override preview because their preview semantics differ.
 */
abstract class AbstractDocumentGenerator implements DocumentGenerator {

    private static final DateTimeFormatter DISPLAY_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    /**
     * Builds a map from entity name to the view names that include it.
     *
     * @param forLabels {@code true} to index label membership, {@code false} for relationship types
     */
    static Map<String, List<String>> buildEntityViewMembership(SchemaDocument doc, boolean forLabels) {
        Map<String, List<String>> membership = new LinkedHashMap<>();
        for (var view : doc.views()) {
            var names = forLabels ? view.getLabels() : view.getRelationshipTypes();
            for (var name : names) {
                membership.computeIfAbsent(name, ignored -> new ArrayList<>()).add(view.getName());
            }
        }
        return membership;
    }

    /**
     * Writes each view image to a {@code views/} subdirectory under {@code outputDir} and
     * returns a map from view name to its relative path. An empty input produces an empty map.
     */
    protected static Map<String, String> writeViewImages(Map<String, byte[]> viewImages, Path outputDir)
            throws IOException {
        if (viewImages.isEmpty()) {
            return Map.of();
        }
        Path viewsDir = outputDir.resolve("views");
        Files.createDirectories(viewsDir);
        Map<String, String> imagePaths = new LinkedHashMap<>();
        for (var entry : viewImages.entrySet()) {
            String slug = sanitizeFileName(entry.getKey());
            Files.write(viewsDir.resolve(slug + ".png"), entry.getValue());
            imagePaths.put(entry.getKey(), "views/" + slug + ".png");
        }
        return imagePaths;
    }

    /**
     * Converts a display name to a safe filename slug.
     */
    static String sanitizeFileName(String name) {
        return name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
    }

    /**
     * Formats a capture timestamp for display in generated documents.
     */
    static String formatInstant(Instant instant) {
        return instant != null ? DISPLAY_FORMAT.format(instant) : "";
    }

    /**
     * Escapes a string for safe inclusion in HTML content. Null becomes an empty string.
     */
    static String htmlEsc(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * Builds the preview response by rendering one block per entity. Labels and relationships
     * are concatenated into one block each. HTML and DOCX override this.
     */
    @Override
    public PreviewResponse preview(SchemaDocument doc, GenerateOptions options) {
        var labelMembership = buildEntityViewMembership(doc, true);
        var relMembership = buildEntityViewMembership(doc, false);

        var views = doc.views().stream()
                .map(view -> new SectionItem(view.getName(),
                        renderViewBlock(view, "views/" + sanitizeFileName(view.getName()) + ".png", options)))
                .toList();

        return getPreviewResponse(doc, options, labelMembership, relMembership, views);
    }

    protected @NonNull PreviewResponse getPreviewResponse(SchemaDocument doc,
                                                          GenerateOptions options,
                                                          Map<String, List<String>> labelMembership,
                                                          Map<String, List<String>> relMembership,
                                                          List<SectionItem> views) {
        var labelsBlock = doc.nodeLabels().values().stream()
                .map(label -> renderLabelBlock(label,
                        labelMembership.getOrDefault(label.name(), List.of()), options))
                .collect(Collectors.joining());

        var relationsBlock = doc.relationshipTypes().values().stream()
                .map(type -> renderRelBlock(type,
                        relMembership.getOrDefault(type.name(), List.of()), options))
                .collect(Collectors.joining());

        return new PreviewResponse(views, labelsBlock, relationsBlock, renderConstraintsBlock(doc, options));
    }

    /**
     * Renders a single view section.
     */
    protected abstract String renderViewBlock(ViewDefinition view, String imagePath, GenerateOptions options);

    /**
     * Renders a single label section including its property table.
     */
    protected abstract String renderLabelBlock(NodeLabel label, List<String> viewNames, GenerateOptions options);

    /**
     * Renders a single relationship type section including its property table.
     */
    protected abstract String renderRelBlock(RelationshipType type, List<String> viewNames, GenerateOptions options);

    /**
     * Renders the constraints and indexes appendix.
     */
    protected abstract String renderConstraintsBlock(SchemaDocument doc, GenerateOptions options);

    protected Map<String, Object> buildModel(SchemaDocument doc, Map<String, String> imagePaths,
                                             GenerateOptions options) {
        var model = baseModel(options);
        model.put("doc", doc);
        model.put("capturedAt", formatInstant(doc.capturedAt()));
        model.put("imagePaths", imagePaths);
        model.put("labelMembership", buildEntityViewMembership(doc, true));
        model.put("relMembership", buildEntityViewMembership(doc, false));
        model.put("relDisplayNames", relationshipDisplayNames(doc));
        model.put("relParameterised", relationshipParameterisedFlags(doc));
        return model;
    }

    /**
     * Base model carrying option flags shared by every template.
     */
    protected Map<String, Object> baseModel(GenerateOptions options) {
        Map<String, Object> model = new HashMap<>();
        model.put("includeDataSource", options.includeDataSource());
        return model;
    }

    /**
     * The derived human-readable relationship name, keyed by the stored type name. The value
     * is not part of the current JSON, so it is passed into the render context explicitly.
     */
    protected static Map<String, String> relationshipDisplayNames(SchemaDocument doc) {
        var names = new LinkedHashMap<String, String>();
        for (var type : doc.relationshipTypes()) {
            names.put(type.name(), type.displayName());
        }
        return names;
    }

    /**
     * The derived parameterised flag, keyed by the stored type name.
     */
    protected static Map<String, Boolean> relationshipParameterisedFlags(SchemaDocument doc) {
        var flags = new LinkedHashMap<String, Boolean>();
        for (var type : doc.relationshipTypes()) {
            flags.put(type.name(), type.parameterised());
        }
        return flags;
    }
}
