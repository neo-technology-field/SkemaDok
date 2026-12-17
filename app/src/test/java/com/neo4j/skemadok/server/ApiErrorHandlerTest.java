package com.neo4j.skemadok.server;

import com.neo4j.skemadok.schemafile.SchemaFormatException;
import com.neo4j.skemadok.service.SchemaService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies the exact status codes and bodies that {@link ApiErrorHandler} produces, and that
 * unrelated failures rethrow unchanged.
 */
class ApiErrorHandlerTest {

    private final ApiErrorHandler handler = new ApiErrorHandler();

    @Test
    void readFailureReturns500WithTheReadMessage() throws IOException {
        var message = SchemaService.READ_FAILURE_PREFIX + "missing";
        var response = handler.ioError(new IOException(message));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(Map.of("error", message), response.getBody());
    }

    @Test
    void persistFailureReturns500WithThePersistMessage() throws IOException {
        var message = SchemaService.PERSIST_FAILURE_PREFIX + "denied";
        var response = handler.ioError(new IOException(message));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(Map.of("error", message), response.getBody());
    }

    @Test
    void unrelatedIoErrorRethrowsTheSameInstance() {
        var failure = new IOException("Failed to render template");

        var thrown = assertThrows(IOException.class, () -> handler.ioError(failure));

        assertSame(failure, thrown);
    }

    @Test
    void notReadyReturns503WithTheNotReadyMessage() {
        var response = handler.notReady(new IllegalStateException(SchemaService.NOT_READY_MESSAGE));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals(Map.of("error", SchemaService.NOT_READY_MESSAGE), response.getBody());
    }

    @Test
    void unrelatedIllegalStateRethrowsTheSameInstance() {
        var failure = new IllegalStateException("Template missing");

        var thrown = assertThrows(IllegalStateException.class, () -> handler.notReady(failure));

        assertSame(failure, thrown);
    }

    @Test
    void formatErrorOnPutReturns400WithTheFormatMessage() {
        var request = new MockHttpServletRequest("PUT", "/api/schema");
        var response = handler.formatError(new SchemaFormatException("/viewDefinitions: bad"), request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(Map.of("error", "/viewDefinitions: bad"), response.getBody());
    }

    @Test
    void formatErrorOnGetReturns422WithTheFormatMessage() {
        var request = new MockHttpServletRequest("GET", "/api/schema");
        var response = handler.formatError(new SchemaFormatException("Cannot read schema.json at /: bad"), request);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.getStatusCode());
        assertEquals(Map.of("error", "Cannot read schema.json at /: bad"), response.getBody());
    }
}
