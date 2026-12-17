package com.neo4j.skemadok.model;

/**
 * Manual documentation text for a label, relationship type or property.
 *
 * Description and data source share one ownership rule. Collection replaces observed facts. These
 * two fields survive re-collection and merge unless the user clears them. Null becomes empty text
 * at the file boundary, so consumers never check for null.
 */
public record Annotations(String description, String dataSource) {

    public Annotations {
        description = ModelValidation.requireText(description, "Annotation description");
        dataSource = ModelValidation.requireText(dataSource, "Annotation data source");
    }
}
