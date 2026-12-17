package com.neo4j.skemadok.server;

import com.neo4j.skemadok.schemafile.SchemaFormatException;
import com.neo4j.skemadok.service.SchemaService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Map;

/**
 * Renders schema errors as a short pointer and reason.
 *
 * <p>The message names the failing JSON pointer and never echoes the submitted document.
 * An unreadable stored file is 422. A whole-document write format error is 400. A
 * filesystem failure is 500. The not-ready state is 503.
 */
@RestControllerAdvice
public class ApiErrorHandler {

    @ExceptionHandler(SchemaFormatException.class)
    public ResponseEntity<Map<String, String>> formatError(SchemaFormatException failure,
                                                           HttpServletRequest request) {
        var status = HttpMethod.PUT.matches(request.getMethod())
                ? HttpStatus.BAD_REQUEST : HttpStatus.UNPROCESSABLE_ENTITY;
        return ResponseEntity.status(status).body(Map.of("error", failure.getMessage()));
    }

    /**
     * Returns 500 for a schema read or write failure. An unrelated IOException rethrows so
     * generator I/O errors keep their existing default handling and response.
     */
    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, String>> ioError(IOException failure) throws IOException {
        var message = failure.getMessage();
        if (message == null
                || (!message.startsWith(SchemaService.READ_FAILURE_PREFIX)
                && !message.startsWith(SchemaService.PERSIST_FAILURE_PREFIX))) {
            throw failure;
        }
        return ResponseEntity.internalServerError().body(Map.of("error", message));
    }

    /**
     * Returns 503 when the schema file path is not registered. An unrelated
     * IllegalStateException rethrows so generator and template errors keep their existing
     * default handling and response.
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> notReady(IllegalStateException failure)
            throws IllegalStateException {
        if (!SchemaService.NOT_READY_MESSAGE.equals(failure.getMessage())) {
            throw failure;
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", SchemaService.NOT_READY_MESSAGE));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadableBody(HttpMessageNotReadableException failure) {
        return ResponseEntity.badRequest().body(Map.of("error", parserReason(failure)));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> statusError(ResponseStatusException failure) {
        var reason = failure.getReason() == null
                ? failure.getStatusCode().toString() : failure.getReason();
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("error", reason));
    }

    /**
     * Returns a fixed pointer and reason for a body the JSON parser rejected. The parser's own
     * message can quote submitted values, so it is inspected only for the failure category and
     * never returned.
     */
    private static String parserReason(Throwable failure) {
        var cause = failure;
        while (cause != null) {
            var message = cause.getMessage();
            if (message != null && message.contains("Duplicate field")) {
                return "/: duplicate JSON object key";
            }
            if (message != null && message.contains("Trailing token")) {
                return "/: unexpected content after the root object";
            }
            cause = cause.getCause();
        }
        return "/: invalid JSON request body";
    }
}
