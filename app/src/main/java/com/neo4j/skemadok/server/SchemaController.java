package com.neo4j.skemadok.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.service.SchemaService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * REST API for the Vue frontend.
 *
 * HTTP is a current-format boundary. A GET reads any supported file version through the file facade
 * and emits the current tree. A PUT accepts only a current whole document. The server rejects a 1.0
 * body instead of migrating it, because the UI is not a migration entry point.
 */
@RestController
@RequestMapping("/api")
public class SchemaController {

    private final SchemaService schemaService;
    private final SchemaJson schemaJson;

    public SchemaController(SchemaService schemaService, SchemaJson schemaJson) {
        this.schemaService = schemaService;
        this.schemaJson = schemaJson;
    }

    @GetMapping("/schema")
    public ObjectNode getSchema() throws IOException {
        return schemaJson.encode(schemaService.load());
    }

    @GetMapping("/schema/filename")
    public String getSchemaFilename() {
        return schemaService.getFileName();
    }

    @PutMapping("/schema")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveSchema(@RequestBody JsonNode body) throws IOException {
        schemaService.save(schemaJson.decodeCurrent(body));
    }
}
