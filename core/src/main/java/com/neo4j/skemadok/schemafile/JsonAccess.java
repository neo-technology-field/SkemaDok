package com.neo4j.skemadok.schemafile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Field access and validation shared by the version readers.
 *
 * Each failure names a JSON pointer and a reason, because an operator reads migration errors for a
 * customer file. The helpers distinguish a missing key from an explicit null. The 2.0 format
 * requires the key. The 1.0 reader documents defaults for absent values.
 */
final class JsonAccess {

    private JsonAccess() {
    }

    static String child(String pointer, String field) {
        return pointer + "/" + escape(field);
    }

    static String child(String pointer, int index) {
        return pointer + "/" + index;
    }

    static String escape(String token) {
        return token.replace("~", "~0").replace("/", "~1");
    }

    static SchemaFormatException error(String pointer, String reason) {
        var location = pointer.isEmpty() ? "/" : pointer;
        return new SchemaFormatException(location + ": " + reason);
    }

    static ObjectNode requireObject(JsonNode node, String pointer) throws SchemaFormatException {
        if (node == null || !node.isObject()) {
            throw error(pointer, "expected a JSON object");
        }
        return (ObjectNode) node;
    }

    static ArrayNode requireArray(JsonNode node, String pointer) throws SchemaFormatException {
        if (node == null || !node.isArray()) {
            throw error(pointer, "expected a JSON array");
        }
        return (ArrayNode) node;
    }

    static JsonNode requireField(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        if (!object.has(field)) {
            throw error(child(pointer, field), "required field is missing");
        }
        return object.get(field);
    }

    static void rejectUnknown(ObjectNode object, String pointer, Set<String> allowed)
            throws SchemaFormatException {
        Iterator<String> names = object.fieldNames();
        while (names.hasNext()) {
            var name = names.next();
            if (!allowed.contains(name)) {
                throw error(child(pointer, name), "unknown field");
            }
        }
    }

    static String requireText(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        return asText(node, child(pointer, field));
    }

    static String asText(JsonNode node, String pointer) throws SchemaFormatException {
        if (!node.isTextual()) {
            throw error(pointer, "expected a string");
        }
        return node.textValue();
    }

    static String requireName(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var value = requireText(object, field, pointer);
        if (value.isBlank()) {
            throw error(child(pointer, field), "must not be blank");
        }
        return value;
    }

    static String nullableText(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        if (node.isNull()) {
            return null;
        }
        return asText(node, child(pointer, field));
    }

    static String optionalText(ObjectNode object, String field, String pointer, String fallback)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return fallback;
        }
        return asText(object.get(field), child(pointer, field));
    }

    static long requireLong(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        return asLong(node, child(pointer, field));
    }

    static long asLong(JsonNode node, String pointer) throws SchemaFormatException {
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw error(pointer, "expected an integer");
        }
        return node.longValue();
    }

    static long requireCount(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var value = requireLong(object, field, pointer);
        if (value < 0) {
            throw error(child(pointer, field), "must be non-negative");
        }
        return value;
    }

    static Long nullableLong(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        if (node.isNull()) {
            return null;
        }
        return asLong(node, child(pointer, field));
    }

    static Long optionalLong(ObjectNode object, String field, String pointer, Long fallback)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return fallback;
        }
        return asLong(object.get(field), child(pointer, field));
    }

    static int requireInt(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw error(child(pointer, field), "expected an integer");
        }
        return node.intValue();
    }

    static int optionalInt(ObjectNode object, String field, String pointer, int fallback)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return fallback;
        }
        var node = object.get(field);
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw error(child(pointer, field), "expected an integer");
        }
        return node.intValue();
    }

    static boolean requireBoolean(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        if (!node.isBoolean()) {
            throw error(child(pointer, field), "expected a boolean");
        }
        return node.booleanValue();
    }

    static boolean optionalBoolean(ObjectNode object, String field, String pointer,
            boolean fallback) throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return fallback;
        }
        var node = object.get(field);
        if (!node.isBoolean()) {
            throw error(child(pointer, field), "expected a boolean");
        }
        return node.booleanValue();
    }

    static double requireNumber(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        if (!node.isNumber()) {
            throw error(child(pointer, field), "expected a number");
        }
        var value = node.doubleValue();
        if (!Double.isFinite(value)) {
            throw error(child(pointer, field), "must be finite");
        }
        return value;
    }

    static double optionalNumber(ObjectNode object, String field, String pointer, double fallback)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return fallback;
        }
        var node = object.get(field);
        if (!node.isNumber() || !Double.isFinite(node.doubleValue())) {
            throw error(child(pointer, field), "expected a finite number");
        }
        return node.doubleValue();
    }

    static List<String> requireStringArray(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        var node = requireField(object, field, pointer);
        return stringArray(node, child(pointer, field));
    }

    static List<String> optionalStringArray(ObjectNode object, String field, String pointer)
            throws SchemaFormatException {
        if (!object.has(field) || object.get(field).isNull()) {
            return List.of();
        }
        return stringArray(object.get(field), child(pointer, field));
    }

    static List<String> stringArray(JsonNode node, String pointer) throws SchemaFormatException {
        var array = requireArray(node, pointer);
        var values = new ArrayList<String>(array.size());
        for (int i = 0; i < array.size(); i++) {
            var element = array.get(i);
            if (!element.isTextual()) {
                throw error(child(pointer, i), "expected a string");
            }
            values.add(element.textValue());
        }
        return List.copyOf(values);
    }
}
