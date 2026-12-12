package com.calpano.uniapi.validation;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Finds strings that are not whole Unicode text: half of a surrogate pair, as a JSON escape {@code "\ud83c"} gives it.
 * Such a string is valid JSON and its bytes valid UTF-8, so neither the JSON parser nor {@link
 * com.calpano.uniapi.adapter.BodyText} refuses it; but no charset can encode it. An executor that writes it to a file
 * failed with 500 {@code UnmappableCharacterException} (adir, bcard, shannon) or stored {@code ?} (cardui), and {@link
 * com.calpano.uniapi.executor.RemoteRestExecutor} sent it as {@code ?}. It comes from JavaScript's {@code slice} or Java's
 * {@code substring} cutting through an emoji. Refused, as I-JSON (RFC 7493) does, in any string value or object key at
 * any depth. Decided 2026-12-12 (round-30 feedback).
 */
public final class WholeCharacters {

    /** Where a string holds half of a surrogate pair: {@code index} counts UTF-16 units from 0. */
    public record Half(String path, String key, int index, char unit) {

        /** {@code has half of a surrogate pair (\ud83c) at character 7; send whole characters} */
        public String message() {
            return (key.isEmpty() ? "has" : "has a key, \"" + escaped(key) + "\", with")
                    + " half of a surrogate pair (" + String.format("\\u%04x", (int) unit) + ") at character "
                    + (index + 1) + "; send whole characters";
        }
    }

    private WholeCharacters() {}

    /**
     * {@code s} with each half of a surrogate pair as its escape, {@code x \ud83c}: a message that showed the half
     * itself would be written as {@code ?}, as everything else is.
     */
    public static String escaped(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1)))
                b.append(c).append(s.charAt(++i));
            else if (Character.isSurrogate(c)) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.toString();
    }

    /** The index of the first unpaired surrogate in {@code s}, or -1. */
    public static int halfAt(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) i++;
                else return i;
            } else if (Character.isLowSurrogate(c)) return i;
        }
        return -1;
    }

    /** The halves in {@code value} and everything in it, at most {@code max}. */
    public static List<Half> find(@Nullable Object value, String path, int max) {
        List<Half> found = new ArrayList<>();
        walk(value, path, found, max);
        return found;
    }

    /**
     * The halves in a Jackson tree, its strings and object keys at any depth, at most {@code max}: for an executor that
     * holds its arguments as a {@code JsonNode}. Decided 2026-12-12 (round-31 feedback).
     */
    public static List<Half> find(com.fasterxml.jackson.databind.@Nullable JsonNode value, String path, int max) {
        return find((Object) value, path, max);
    }

    private static void walk(@Nullable Object value, String path, List<Half> found, int max) {
        if (found.size() >= max) return;
        switch (value) {
            case null -> { }
            case CharSequence cs -> {
                String s = cs.toString();
                int i = halfAt(s);
                if (i >= 0) found.add(new Half(path, "", i, s.charAt(i)));
            }
            case com.fasterxml.jackson.databind.JsonNode n when n.isTextual() -> walk(n.textValue(), path, found, max);
            case com.fasterxml.jackson.databind.JsonNode n when n.isObject() -> {
                var fields = n.fields();
                while (fields.hasNext()) {
                    var e = fields.next();
                    String k = e.getKey();
                    int i = halfAt(k);
                    if (i >= 0 && found.size() < max) found.add(new Half(path, k, i, k.charAt(i)));
                    walk(e.getValue(), path.isEmpty() ? k : ArgumentValidator.child(path, k), found, max);
                }
            }
            case com.fasterxml.jackson.databind.JsonNode n when n.isArray() -> {
                for (int i = 0; i < n.size(); i++) walk(n.get(i), path + "[" + i + "]", found, max);
            }
            case com.fasterxml.jackson.databind.JsonNode ignored -> { }
            case Map<?, ?> m -> {
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    String k = String.valueOf(e.getKey());
                    String child = path.isEmpty() ? k : ArgumentValidator.child(path, k);
                    int i = halfAt(k);
                    if (i >= 0 && found.size() < max) found.add(new Half(path, k, i, k.charAt(i)));
                    walk(e.getValue(), child, found, max);
                }
            }
            case Collection<?> c -> {
                int i = 0;
                for (Object item : c) walk(item, path + "[" + i++ + "]", found, max);
            }
            case Object[] a -> {
                for (int i = 0; i < a.length; i++) walk(a[i], path + "[" + i + "]", found, max);
            }
            default -> { }
        }
    }
}
