package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.model.SchemaDocument;

/**
 * Reads one supported file format and returns the complete current model.
 *
 * <p>Instances are registered by their exact version token. A reader must verify that the tree
 * it is given carries its own version. Dispatch is not a substitute for the reader's own check.
 */
public interface SchemaReader {

    String version();

    SchemaDocument read(ObjectNode root) throws SchemaFormatException;
}
