package com.calpano.uniapi.validation;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;

/**
 * JSON text a caller sent holds one value: {@code {"email": "x"},{"firstName": "Y"}}, {@code {…} {…}}, {@code
 * {…}&{"limit": 0}} or {@code {…}garbage} is refused, where a parser that reads one value ignores the rest without a
 * word and the call did half of what was typed. White space after the value is fine. Decided 2026-12-12 (round-25
 * feedback): every transport (a REST body, an MCP message, JSON text of an argument) requires the end of the input
 * after the value.
 */
public final class JsonText {

    /** Reads one value and refuses anything after it. */
    public static final ObjectMapper ONE_VALUE = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /**
     * {@link #ONE_VALUE} that also refuses a key given twice in one object, for JSON text an argument carries (the
     * CLI's {@code --filter '{…}'}, {@link TextForms}): such text is no value to pass on.
     */
    public static final ObjectMapper STRICT = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private static final JsonFactory FACTORY = new JsonFactory();

    private JsonText() {}

    /** Where in a text something is, from 1. */
    public record Position(int line, int column) {

        /** {@code (line 1, column 9)}. */
        public String where() {
            return "(line " + line + ", column " + column + ")";
        }

        /** {@code (column 9)} on the first line, else {@code (line 2, column 3)}: for a value typed on one line. */
        public String whereShort() {
            return line == 1 ? "(column " + column + ")" : where();
        }
    }

    /**
     * Where the text goes on after its first JSON value: the first character after it that is no white space
     * ({@code ,} in {@code {"a": 1},{"b": 2}}); null when nothing follows, or when the text does not start with a
     * JSON value (its parser says so where it is read).
     */
    public static @Nullable Position trailing(String json) {
        int end;
        try (JsonParser p = FACTORY.createParser(json)) {
            JsonToken t = p.nextToken();
            if (t == null) return null;
            p.skipChildren();
            p.finishToken();
            long offset = p.currentLocation().getCharOffset();
            if (offset < 0 || offset > json.length()) return null;
            end = (int) offset;
        } catch (Exception notJson) {
            return null;
        }
        for (int i = end; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') continue;
            return position(json, i);
        }
        return null;
    }

    /**
     * Whether {@code text} is the JSON text of exactly one array, as {@link #STRICT} reads it: {@code ["a.txt"]},
     * {@code []}; not {@code [WIP] title}, {@code [1] [2]}, {@code ["a"],["b"]} or an object's text.
     */
    public static boolean isOneArray(String text) {
        return parsesAs(text, '[');
    }

    /** Whether {@code text} is the JSON text of exactly one array or one object, as {@link #STRICT} reads it. */
    public static boolean isOneArrayOrObject(String text) {
        return parsesAs(text, '[') || parsesAs(text, '{');
    }

    private static boolean parsesAs(String text, char open) {
        String t = text.strip();
        if (t.isEmpty() || t.charAt(0) != open) return false;
        try {
            Object value = STRICT.readValue(t, Object.class);
            return open == '[' ? value instanceof java.util.List : value instanceof java.util.Map;
        } catch (Exception notOne) {
            return false;
        }
    }

    /** {@link #trailing(String)} of UTF-8 bytes. */
    public static @Nullable Position trailing(byte[] json) {
        return trailing(new String(json, StandardCharsets.UTF_8));
    }

    private static Position position(String text, int index) {
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < index; i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' && (i + 1 >= text.length() || text.charAt(i + 1) != '\n')) {
                line++;
                lineStart = i + 1;
            }
        }
        return new Position(line, index - lineStart + 1);
    }
}
