package com.neo4j.skemadok.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo4j.skemadok.model.Annotations;
import com.neo4j.skemadok.model.Constraints;
import com.neo4j.skemadok.model.DatabaseMetadata;
import com.neo4j.skemadok.model.LabelClassification;
import com.neo4j.skemadok.model.LabelDisplay;
import com.neo4j.skemadok.model.LabelRole;
import com.neo4j.skemadok.model.LabelStatistics;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.NodeLabels;
import com.neo4j.skemadok.model.Properties;
import com.neo4j.skemadok.model.RelationshipTypes;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import com.neo4j.skemadok.config.AppConfig;
import com.neo4j.skemadok.config.WebMvcConfig;
import com.neo4j.skemadok.service.SchemaService;
import com.neo4j.skemadok.testing.CurrentModelFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP boundary tests against the real controller, service, file facade and Jackson 2
 * converter. A direct controller call would not show whether the request body and response
 * tree survive HTTP conversion, which is the point of this test.
 */
class SchemaControllerTest {

    private final SchemaJson json = new SchemaJson();
    private final SchemaFiles files = SchemaFiles.standard(json);
    private final ObjectMapper mapper = new AppConfig().objectMapper();

    private SchemaService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = new SchemaService(files);
        var controller = new SchemaController(service, json);
        var converters = new ArrayList<HttpMessageConverter<?>>();
        converters.add(new StringHttpMessageConverter());
        new WebMvcConfig(mapper).extendMessageConverters(converters);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiErrorHandler())
                .setMessageConverters(converters.toArray(HttpMessageConverter[]::new))
                .build();
    }

    @Test
    void getReturnsCurrentTreeForLegacyFileWithoutRewritingTheSource(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        Files.copy(CurrentModelFixtures.fixturePath("schemafile/legacy-v1-complete.json"), file);
        var before = Files.readAllBytes(file);
        service.setFilePath(file);

        mvc.perform(get("/api/schema"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$['$schema']").value("skemadok/2.0"))
                .andExpect(jsonPath("$.nodeLabels[0].name").value("Employee"))
                .andExpect(jsonPath("$.nodeLabels[1].name").value("Person"))
                .andExpect(jsonPath("$.nodeLabels[1].statistics.nodeCount").value(6));

        assertArrayEquals(before, Files.readAllBytes(file),
                "opening a legacy file for the UI must not rewrite it");
    }

    @Test
    void explicitSaveAfterOpeningLegacyWritesValidCurrentFormat(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        Files.copy(CurrentModelFixtures.fixturePath("schemafile/legacy-v1-complete.json"), file);
        service.setFilePath(file);
        var originalEditTime = files.read(file).lastEditedAt();

        var opened = mvc.perform(get("/api/schema"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON).content(opened))
                .andExpect(status().isNoContent());

        var saved = files.read(file);
        assertEquals("Person", saved.nodeLabels().get("Person").name());
        assertTrue(Files.readString(file).contains("skemadok/2.0"));
        assertTrue(saved.lastEditedAt().isAfter(originalEditTime));
    }

    @Test
    void getReturnsTheFilenameNotASecondGraphEndpoint(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        service.setFilePath(file);

        mvc.perform(get("/api/schema/filename"))
                .andExpect(status().isOk())
                .andExpect(content().string("schema.json"));
    }

    @Test
    void invalidCurrentFileReturns422WithPointerAndReasonButNoDocumentBody(@TempDir Path dir)
            throws Exception {
        var file = dir.resolve("schema.json");
        Files.writeString(file, """
                {"$schema":"skemadok/2.0","customerSecretX":"do not leak"}
                """);
        service.setFilePath(file);

        mvc.perform(get("/api/schema"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error", startsWith("Cannot read ")))
                .andExpect(jsonPath("$.error", containsString("/")))
                .andExpect(jsonPath("$.error", not(containsString("do not leak"))));
    }

    @Test
    void missingFileAfterStartupReturns500(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        service.setFilePath(file);
        Files.delete(file);

        mvc.perform(get("/api/schema"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error",
                        startsWith(SchemaService.READ_FAILURE_PREFIX)));
    }

    @Test
    void unconfiguredServiceReturns503() throws Exception {
        mvc.perform(get("/api/schema"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value(SchemaService.NOT_READY_MESSAGE));
    }

    @Test
    void legacyPutReturns400AndLeavesTheFileUntouched(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        var before = Files.readAllBytes(file);
        service.setFilePath(file);
        var legacy = Files.readString(
                CurrentModelFixtures.fixturePath("schemafile/legacy-v1-complete.json"));

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON).content(legacy))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("/$schema")));

        assertArrayEquals(before, Files.readAllBytes(file), "HTTP must not migrate a legacy upload");
    }

    @Test
    void invalidCurrentPutReturns400AndLeavesTheFileUntouched(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        var before = Files.readAllBytes(file);
        service.setFilePath(file);

        var body = json.encode(document("Person"));
        var labels = (com.fasterxml.jackson.databind.node.ArrayNode) body.get("nodeLabels");
        ((com.fasterxml.jackson.databind.node.ObjectNode) labels.get(0).get("statistics"))
                .remove("nodeCount");

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("nodeCount")));

        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void decimalCountIsRejectedAs400(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        service.setFilePath(file);
        var body = json.encode(document("Person"));
        var labels = (com.fasterxml.jackson.databind.node.ArrayNode) body.get("nodeLabels");
        ((com.fasterxml.jackson.databind.node.ObjectNode) labels.get(0).get("statistics"))
                .put("nodeCount", 1.5);

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void validCurrentPutWritesTheCurrentFormat(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        service.setFilePath(file);
        var body = json.encode(document("Person"));

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isNoContent());

        var saved = files.read(file);
        assertEquals("Person", saved.nodeLabels().get("Person").name());
        assertEquals(json.CURRENT_VERSION, json.encode(saved).get("$schema").textValue());
    }

    @Test
    void writeFailureReturns500WithoutReplacingExistingBytes(@TempDir Path dir) throws Exception {
        var target = dir.resolve("not-a-file");
        Files.createDirectory(target);
        service.setFilePath(target);
        var body = json.encode(document("Person"));

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error",
                        startsWith(SchemaService.PERSIST_FAILURE_PREFIX)));
    }

    @Test
    void rawDuplicateObjectKeyReturns400BeforeTheTreeIsBuiltAndLeavesBytesUntouched(
            @TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        var before = Files.readAllBytes(file);
        service.setFilePath(file);
        var body = new String(mapper.writeValueAsBytes(json.encode(document("Person"))),
                StandardCharsets.UTF_8)
                .replace("\"role\":\"ENTITY\"", "\"role\":\"ENTITY\",\"role\":\"HIERARCHY\"");

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("duplicate")))
                .andExpect(jsonPath("$.error", not(containsString("HIERARCHY"))));

        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void rawTrailingDocumentReturns400AndLeavesBytesUntouched(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        var before = Files.readAllBytes(file);
        service.setFilePath(file);
        var valid = mapper.writeValueAsBytes(json.encode(document("Person")));
        var body = new byte[valid.length + 2];
        System.arraycopy(valid, 0, body, 0, valid.length);
        body[valid.length] = '{';
        body[valid.length + 1] = '}';

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("after the root object")));

        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void rawSyntaxErrorReturnsSanitised400AndLeavesBytesUntouched(@TempDir Path dir) throws Exception {
        var file = dir.resolve("schema.json");
        files.write(file, document("Person"));
        var before = Files.readAllBytes(file);
        service.setFilePath(file);
        var body = "{\"$schema\":\"skemadok/2.0\",\"secretValue\":\"raw submitted text\",\"nodeLabels\":[";

        mvc.perform(put("/api/schema").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("/")))
                .andExpect(jsonPath("$.error", not(containsString("raw submitted text"))))
                .andExpect(jsonPath("$.error", not(containsString("secretValue"))));

        assertArrayEquals(before, Files.readAllBytes(file));
    }

    private static SchemaDocument document(String labelName) {
        var label = new NodeLabel(labelName, new LabelStatistics(6, List.of()), Properties.empty(),
                new LabelClassification(LabelRole.ENTITY, null, List.of()),
                new Annotations("", ""), new LabelDisplay(null, List.of()), false);
        return new SchemaDocument(null, null, new DatabaseMetadata("", "neo4j", "5.26.0"),
                NodeLabels.of(List.of(label)), RelationshipTypes.empty(), Constraints.empty(),
                List.of(), List.of());
    }
}
