package com.neo4j.skemadok.generator;

/**
 * A named, format-ready content block returned by the preview endpoint.
 *
 * <p>The text is in format-native syntax (AsciiDoc, Markdown) or HTML depending on the
 * requested format. The frontend copies it directly to the clipboard.
 */
public record SectionItem(String name, String text) {
}
