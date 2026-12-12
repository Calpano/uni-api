package com.calpano.uniapi.validation;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The keys a JSON text gives more than once in one object: {@code {"plan": "team", "plan": "basic"}}. A parser that
 * builds a tree or a map keeps the last and drops the other without a word, so that a call did what one of the two
 * asked; uni-api refuses it instead, {@code plan: is given more than once}, rule {@code duplicate}, {@code
 * BAD_ARGUMENT}. Decided 2026-12-12 (round-24 feedback): backstart-mock's {@code grant {"plan": "team", "plan":
 * "basic"}} answered 200 and granted basic.
 *
 * <p>The adapters read a request into a tree first (the JSON-RPC envelope of MCP, a REST body), so the keys are
 * found here on the text, with where each is: a path of keys and array indexes from the top.
 */
public final class JsonDuplicates {

    private static final JsonFactory FACTORY = new JsonFactory();

    private JsonDuplicates() {}

    /**
     * Each key given more than once, as its path from the top: {@code ["plan"]}, {@code ["params", "arguments",
     * "plan"]}, {@code [0, "id"]} (an {@link Integer} for an array index); once per key and object, in the order of
     * the text. Empty for text that is not JSON: its parser says so where it is read.
     */
    public static List<List<Object>> find(String json) {
        List<List<Object>> out = new ArrayList<>();
        try (JsonParser p = FACTORY.createParser(json)) {
            if (p.nextToken() == null) return out;
            walk(p, new ArrayList<>(), out);
        } catch (IOException | RuntimeException notJson) {
            // reported by the parser that reads it, as before
        }
        return out;
    }

    /** {@link #find(String)} on bytes, UTF-8 or as JSON detects its encoding. */
    public static List<List<Object>> find(byte[] json) {
        List<List<Object>> out = new ArrayList<>();
        try (JsonParser p = FACTORY.createParser(json)) {
            if (p.nextToken() == null) return out;
            walk(p, new ArrayList<>(), out);
        } catch (IOException | RuntimeException notJson) {
            // reported by the parser that reads it
        }
        return out;
    }

    private static void walk(JsonParser p, List<Object> path, List<List<Object>> out) throws IOException {
        JsonToken t = p.currentToken();
        if (t == JsonToken.START_OBJECT) {
            Set<String> seen = new HashSet<>();
            Set<String> reported = new HashSet<>();
            while (p.nextToken() == JsonToken.FIELD_NAME) {
                String name = p.currentName();
                p.nextToken();
                path.add(name);
                if (!seen.add(name) && reported.add(name)) out.add(List.copyOf(path));
                walk(p, path, out);
                path.removeLast();
            }
        } else if (t == JsonToken.START_ARRAY) {
            int i = 0;
            while (p.nextToken() != JsonToken.END_ARRAY) {
                path.add(i++);
                walk(p, path, out);
                path.removeLast();
            }
        }
    }

    /**
     * The duplicates under {@code prefix} (the path of the arguments object in the text), as violations of the
     * arguments: {@code plan: is given more than once}, {@code filter.status: is given more than once} for a key
     * of an object argument, rule {@code duplicate}.
     */
    public static List<Violation> violations(List<List<Object>> duplicates, List<Object> prefix) {
        List<Violation> out = new ArrayList<>();
        for (List<Object> d : duplicates) {
            if (d.size() <= prefix.size() || !d.subList(0, prefix.size()).equals(prefix)) continue;
            List<Object> rest = d.subList(prefix.size(), d.size());
            if (!(rest.get(0) instanceof String parameter)) continue;
            out.add(new Violation(parameter, path(parameter, rest.subList(1, rest.size())), "duplicate",
                    "is given more than once"));
        }
        return out;
    }

    /** {@code parameter.key[2].other}: the keys and indexes {@code rest} under a parameter, as the validator writes a path. */
    public static String path(String parameter, List<Object> rest) {
        String path = parameter;
        for (Object segment : rest)
            path = segment instanceof Integer i ? path + "[" + i + "]" : ArgumentValidator.child(path, (String) segment);
        return path;
    }
}
