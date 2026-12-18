package dev.orthlib.api.presentation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** Strict typed access with source paths. Kept inside the data-only API package. */
record ManifestNode(JsonElement value, String path) {

    JsonObject object() throws ManifestException {
        if (!value.isJsonObject()) {
            throw invalid("Expected object");
        }
        return value.getAsJsonObject();
    }

    ManifestNode field(String name) throws ManifestException {
        var child = object().get(name);
        if (child == null) {
            throw new ManifestException(path + "." + name, "Required property is missing");
        }
        return new ManifestNode(child, path + "." + name);
    }

    boolean has(String name) throws ManifestException {
        return object().has(name);
    }

    List<ManifestNode> elements() throws ManifestException {
        if (!value.isJsonArray()) {
            throw invalid("Expected array");
        }
        List<ManifestNode> nodes = new ArrayList<>();
        for (var item : value.getAsJsonArray()) {
            nodes.add(new ManifestNode(item, path + "[" + nodes.size() + "]"));
        }
        return nodes;
    }

    String string() throws ManifestException {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw invalid("Expected string");
        }
        return value.getAsString();
    }

    int integer() throws ManifestException {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw invalid("Expected integer");
        }
        try {
            return value.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException error) {
            throw new ManifestException(path, "Expected exact 32-bit integer", error);
        }
    }

    ManifestException invalid(String message) {
        return new ManifestException(path, message);
    }

}
