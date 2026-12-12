package com.calpano.uniapi.format;

import com.calpano.uniapi.model.Formats.Rendering;
import com.calpano.uniapi.model.TextViews;
import com.calpano.uniapi.model.core.TextView;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.AnyType;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.ParameterType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import org.jspecify.annotations.Nullable;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes a result value in a format uni-api renders itself. The value is what the executor returned
 * (maps, lists, records, scalars); its declared type gives the column order of tables.
 */
public final class ResultRenderer {

    /** Where the text goes: a person at a terminal, or a program. */
    public enum Audience {
        /** Aligned tables with a header row, pretty JSON. */
        TERMINAL,
        /** Tab-separated lines without a header row, compact JSON: easy to cut, sort and grep, as {@code gh} does. */
        PROGRAM
    }

    static final ObjectMapper JSON = JsonMapper.builder().addModule(new Jdk8Module()).build();
    private static final ObjectMapper YAML = new ObjectMapper(
            YAMLFactory.builder().disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                    .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES).build())
            .registerModule(new Jdk8Module());

    private ResultRenderer() {}

    public static String render(Rendering rendering, @Nullable Object value, ParameterType type,
                                ApiDefinition def, Audience audience) {
        return render(rendering, value, type, null, def, audience);
    }

    /**
     * Writes {@code value} in {@code rendering}. The text view is the value's own if it is
     * {@link TextPresentable}, else {@code view} if one is declared, else the generic view.
     */
    public static String render(Rendering rendering, @Nullable Object value, @Nullable ParameterType type,
                                @Nullable TextView view, ApiDefinition def, Audience audience) {
        return render(rendering, value, type, view, def, audience, null);
    }

    /**
     * {@link #render(Rendering, Object, ParameterType, TextView, ApiDefinition, Audience)} for output in {@code
     * charset}: the nested values a table, fields or CSV view writes as JSON write each character the charset cannot
     * encode as its JSON escape ({@link #escapedFor}), as a JSON result does on the CLI; under {@code LC_ALL=C} a fields
     * view showed {@code visits [{"item":"…/Z?rich"}]}. Null, or a UTF charset, changes nothing. Decided 2026-12-12
     * (round-33 feedback). A {@link TextPresentable} is given the charset, UTF-8 for null ({@link TextOutput}), so that
     * it can draw its decoration in what the output holds; uni-api's own views (tables, fields, {@code (none)}) draw
     * only ASCII. Decided 2026-12-12 (round-34 feedback).
     */
    public static String render(Rendering rendering, @Nullable Object value, @Nullable ParameterType type,
                                @Nullable TextView view, ApiDefinition def, Audience audience,
                                java.nio.charset.@Nullable Charset charset) {
        java.nio.charset.Charset cs = charset;
        JsonNode node = value == null ? NullNode.getInstance()
                : value instanceof JsonNode tree ? tree.deepCopy() : JSON.valueToTree(value);
        // what the OpenAPI document and MCP's outputSchema say: a null optional property is left out (round 10)
        if (rendering == Rendering.JSON || rendering == Rendering.YAML || rendering == Rendering.NDJSON)
            withoutOptionalNulls(def, node, type);
        try {
            return switch (rendering) {
                case JSON -> audience == Audience.TERMINAL
                        ? JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n"
                        : JSON.writeValueAsString(node);
                case YAML -> YAML.writeValueAsString(node);
                case NDJSON -> ndjson(node);
                case CSV -> table(node, type, def, ',', cs);
                case TSV -> table(node, type, def, '\t', cs);
                case TEXT -> text(node, value, type, view, def, audience, cs);
            };
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Removes, in place, the {@code null} values of properties that the declared type does not require, in nested
     * objects and arrays too, so that a result satisfies its schema, which writes such a property as
     * {@code {"type": "string"}} without {@code null}, in the OpenAPI document and in MCP's {@code outputSchema} alike.
     * A property of {@code anyType()} keeps its null, which its schema allows; a required one keeps it too, the
     * executor's breach of its declaration, not hidden; a property the type does not declare is left as it is.
     *
     * <p>Decided 2026-12-11 (round-9 feedback) for MCP's {@code structuredContent}: shannon's channel with
     * {@code "description": null} failed its own {@code outputSchema}. Decided 2026-12-11 (round-10 feedback) for every
     * structured rendering of a result, REST's and the CLI's JSON, YAML and NDJSON and MCP's text content, since the
     * live OpenAPI said {@code {"type": "string"}} of what REST answered as {@code null}. Rejected: writing every
     * optional property as nullable ({@code ["string", "null"]}), which says nothing true of the declaration, changes
     * every schema and every client generated from one, and keeps two ways to say "not there"; an {@code allowNull} on
     * properties, a model change for an absent value.
     */
    public static void withoutOptionalNulls(ApiDefinition def, @Nullable JsonNode node, @Nullable ParameterType declared) {
        if (declared == null || node == null) return;
        ParameterType type;
        try {
            type = def.resolve(declared);
        } catch (IllegalArgumentException unresolvable) {
            return;
        }
        if (type instanceof ObjectType ot && node instanceof ObjectNode object) {
            for (Map.Entry<String, ParameterType> property : ot.properties().entrySet()) {
                JsonNode value = object.get(property.getKey());
                if (value == null) continue;
                if (value.isNull()) {
                    if (!ot.required().contains(property.getKey()) && !isAny(def, property.getValue()))
                        object.remove(property.getKey());
                } else {
                    withoutOptionalNulls(def, value, property.getValue());
                }
            }
        } else if (type instanceof ArrayType at && node.isArray()) {
            for (JsonNode item : node) withoutOptionalNulls(def, item, at.items());
        }
    }

    private static boolean isAny(ApiDefinition def, ParameterType type) {
        try {
            return def.resolve(type) instanceof AnyType;
        } catch (IllegalArgumentException unresolvable) {
            return true;
        }
    }

    // ── NDJSON ────────────────────────────────────────────────────────────────

    private static String ndjson(JsonNode node) throws JsonProcessingException {
        if (!node.isArray()) return JSON.writeValueAsString(node) + "\n";
        StringBuilder sb = new StringBuilder();
        for (JsonNode item : node) sb.append(JSON.writeValueAsString(item)).append('\n');
        return sb.toString();
    }

    // ── CSV / TSV ─────────────────────────────────────────────────────────────

    /** A header row, then one row per item. CSV quotes as RFC 4180 says; TSV replaces tabs and line breaks by spaces. */
    private static String table(JsonNode node, ParameterType type, ApiDefinition def, char sep,
                                java.nio.charset.@Nullable Charset cs) {
        ArrayNode rows = asArray(node);
        List<String> columns = columns(rows, type, def);
        StringBuilder sb = new StringBuilder();
        boolean scalars = columns.isEmpty();
        appendRow(sb, scalars ? List.of("value") : columns, sep);
        for (JsonNode row : rows) {
            List<String> cells = new ArrayList<>();
            if (scalars) cells.add(cell(row, cs));
            else for (String c : columns) cells.add(cell(row.get(c), cs));
            appendRow(sb, cells, sep);
        }
        return sb.toString();
    }

    private static void appendRow(StringBuilder sb, List<String> cells, char sep) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) sb.append(sep);
            String c = cells.get(i);
            if (sep == '\t') sb.append(c.replaceAll("[\\t\\r\\n]", " "));
            else if (c.matches("(?s).*[\",\\r\\n].*")) sb.append('"').append(c.replace("\"", "\"\"")).append('"');
            else sb.append(c);
        }
        sb.append('\n');
    }

    // ── Text ──────────────────────────────────────────────────────────────────

    private static String text(JsonNode node, @Nullable Object value, @Nullable ParameterType type,
                               @Nullable TextView view, ApiDefinition def, Audience audience,
                               java.nio.charset.@Nullable Charset cs)
            throws JsonProcessingException {
        // the charset, so that a view can draw its decoration in what the output holds (round-34 feedback)
        if (value instanceof TextPresentable p)
            return p.toText(new TextOutput(audience, cs == null ? java.nio.charset.StandardCharsets.UTF_8 : cs));
        if (value instanceof CharSequence chars) return chars.toString();
        if (view != null && !node.isNull()) {
            switch (view.kind()) {
                case JSON -> {
                    return audience == Audience.TERMINAL
                            ? JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n"
                            : JSON.writeValueAsString(node) + "\n";
                }
                case FIELDS -> {
                    if (node.isObject()) return fieldLines(node, view.columns(), List.of(), audience, cs);
                }
                case TABLE -> {
                    String table = tableView(node, type, view, def, audience, cs);
                    if (table != null) return table;
                }
            }
        }
        return generic(node, type, def, audience, cs);
    }

    /** The view of {@link #text} without a declaration. */
    private static String generic(JsonNode node, @Nullable ParameterType type, ApiDefinition def, Audience audience,
                                  java.nio.charset.@Nullable Charset cs) {
        if (node.isNull()) return "";
        if (node.isValueNode()) return node.asText();
        if (node.isObject()) return fieldLines(node, List.of(), List.of(), audience, cs);
        ArrayNode rows = (ArrayNode) node;
        return rows(rows, columns(rows, type, def), audience, cs);
    }

    /**
     * A table view: the array at the view's path as rows. On a terminal the other scalar fields of the
     * result come first, as {@code key: value} lines. Null if the value has no array there.
     */
    private static @Nullable String tableView(JsonNode node, @Nullable ParameterType type, TextView view,
                                              ApiDefinition def, Audience audience,
                                              java.nio.charset.@Nullable Charset cs) {
        String path = view.path() == null ? "" : view.path();
        JsonNode at = path.isEmpty() ? node : node.at("/" + path.replace('.', '/'));
        if (!at.isArray()) return null;
        ArrayNode rows = (ArrayNode) at;
        List<String> columns = view.columns().isEmpty()
                ? columns(rows, TextViews.typeAt(type, path, def), def) : view.columns();
        String table = rows(rows, columns, audience, cs);
        if (audience == Audience.PROGRAM || path.isEmpty() || !node.isObject()) return table;
        String head = path.contains(".") ? path.substring(0, path.indexOf('.')) : path;
        List<String> scalars = new ArrayList<>();
        node.fieldNames().forEachRemaining(k -> {
            if (!k.equals(head) && node.get(k).isValueNode() && !node.get(k).isNull()) scalars.add(k);
        });
        if (scalars.isEmpty()) return table;
        return fieldLines(node, scalars, List.of(), audience, cs) + "\n" + table;
    }

    /**
     * Fields of an object as lines: {@code key: value}, aligned, on a terminal; {@code key<TAB>value}
     * in a pipe. {@code only} empty means all fields.
     */
    private static String fieldLines(JsonNode node, List<String> only, List<String> skip, Audience audience,
                                     java.nio.charset.@Nullable Charset cs) {
        List<String[]> lines = new ArrayList<>();
        if (only.isEmpty()) {
            node.fields().forEachRemaining(e -> {
                if (!skip.contains(e.getKey())) lines.add(new String[]{e.getKey(), cell(e.getValue(), cs)});
            });
        } else {
            for (String k : only) lines.add(new String[]{k, cell(node.get(k), cs)});
        }
        if (audience == Audience.PROGRAM) return join(lines, "\t");
        int w = lines.stream().mapToInt(l -> l[0].length()).max().orElse(0) + 1;
        StringBuilder sb = new StringBuilder();
        for (String[] l : lines) sb.append(pad(l[0] + ":", w)).append("  ").append(l[1]).append('\n');
        return sb.toString();
    }

    /**
     * Rows of an array: an aligned table with a header on a terminal, tab-separated rows in a pipe.
     * Without columns, the items are not objects: one per line. No rows: nothing in a pipe; on a terminal the
     * header, or {@code (none)} without columns.
     */
    private static String rows(ArrayNode rows, List<String> columns, Audience audience,
                               java.nio.charset.@Nullable Charset cs) {
        // no rows: nothing for a program (so that a pipe counts no line); on a terminal the header where the columns
        // are known, else "(none)", so that a person sees that the command ran (decided 2026-12-11, round-9 feedback)
        if (rows.isEmpty() && (audience == Audience.PROGRAM || columns.isEmpty()))
            return audience == Audience.PROGRAM ? "" : "(none)\n";
        if (columns.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode row : rows) sb.append(cell(row, cs)).append('\n');
            return sb.toString();
        }
        List<String[]> lines = new ArrayList<>();
        for (JsonNode row : rows) {
            String[] cells = new String[columns.size()];
            for (int i = 0; i < cells.length; i++) cells[i] = cell(row.get(columns.get(i)), cs);
            lines.add(cells);
        }
        if (audience == Audience.PROGRAM) return join(lines, "\t");
        lines.add(0, columns.stream().map(c -> c.toUpperCase(java.util.Locale.ROOT)).toArray(String[]::new));
        int[] w = new int[columns.size()];
        for (String[] l : lines) for (int i = 0; i < l.length; i++) w[i] = Math.max(w[i], l[i].length());
        StringBuilder sb = new StringBuilder();
        for (String[] l : lines) {
            for (int i = 0; i < l.length; i++) {
                if (i == l.length - 1) sb.append(l[i]);
                else sb.append(pad(l[i], w[i])).append("  ");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static ArrayNode asArray(JsonNode node) {
        if (node.isArray()) return (ArrayNode) node;
        ArrayNode a = JSON.createArrayNode();
        if (!node.isNull()) a.add(node);
        return a;
    }

    /**
     * The columns of an array of objects: the declared properties of its items, in order, then any
     * other key the data has. Empty when the items are not objects.
     */
    private static List<String> columns(ArrayNode rows, @Nullable ParameterType type, ApiDefinition def) {
        Set<String> cols = new LinkedHashSet<>();
        ParameterType t = type == null ? null : def.resolve(type);
        if (t instanceof ArrayType at && def.resolve(at.items()) instanceof ObjectType ot)
            cols.addAll(ot.properties().keySet());
        boolean objects = false;
        for (JsonNode row : rows) {
            if (!row.isObject()) continue;
            objects = true;
            for (Iterator<Map.Entry<String, JsonNode>> it = row.fields(); it.hasNext(); ) cols.add(it.next().getKey());
        }
        return objects || !cols.isEmpty() && rows.isEmpty() ? new ArrayList<>(cols) : List.of();
    }

    /**
     * A value in one cell: scalars as text, nested values as compact JSON, null as nothing. The JSON escapes what
     * {@code cs} cannot encode (round-33 feedback).
     */
    private static String cell(@Nullable JsonNode v, java.nio.charset.@Nullable Charset cs) {
        if (v == null || v.isNull() || v.isMissingNode()) return "";
        if (v.isValueNode()) return v.asText();
        try {
            return escapedFor(JSON.writeValueAsString(v), cs);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * JSON text with each character {@code charset} cannot encode written as its JSON escape, {@code
     * "Gr\\u00f6\\u00dfe"}: the same JSON, which the charset can hold. Half of a surrogate pair, which no charset
     * encodes, is escaped in UTF-8 too; otherwise UTF-8 and a null charset leave the text as it is. The CLI writes JSON
     * results so (round 31), JSON text views and NDJSON (round 32), and the JSON of nested values in tables and fields
     * (round 33).
     */
    public static String escapedFor(String json, java.nio.charset.@Nullable Charset charset) {
        if (charset == null) return json;
        boolean unicode = charset.name().startsWith("UTF-");
        if (unicode && com.calpano.uniapi.validation.WholeCharacters.halfAt(json) < 0) return json;
        java.nio.charset.CharsetEncoder encoder = charset.newEncoder();
        StringBuilder b = null;
        for (int i = 0; i < json.length(); ) {
            int cp = json.codePointAt(i);
            int n = Character.charCount(cp);
            boolean whole = !(Character.isSurrogate(json.charAt(i)) && n == 1);
            boolean ok = cp < 0x80 || whole && (unicode || encoder.canEncode(json.substring(i, i + n)));
            if (!ok) {
                if (b == null) b = new StringBuilder(json.length() + 16).append(json, 0, i);
                for (int j = i; j < i + n; j++) b.append(String.format("\\u%04x", (int) json.charAt(j)));
            } else if (b != null) {
                b.append(json, i, i + n);
            }
            i += n;
        }
        return b == null ? json : b.toString();
    }

    private static String join(List<String[]> lines, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String[] l : lines) sb.append(String.join(sep, l)).append('\n');
        return sb.toString();
    }

    private static String pad(String s, int width) {
        return s.length() >= width ? s : s + " ".repeat(width - s.length());
    }
}
