package com.calpano.uniapi.format;

import com.calpano.uniapi.model.Formats.Rendering;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.ParameterType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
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
        JsonNode node = value == null ? NullNode.getInstance() : JSON.valueToTree(value);
        try {
            return switch (rendering) {
                case JSON -> audience == Audience.TERMINAL
                        ? JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n"
                        : JSON.writeValueAsString(node);
                case YAML -> YAML.writeValueAsString(node);
                case NDJSON -> ndjson(node);
                case CSV -> table(node, type, def, ',');
                case TSV -> table(node, type, def, '\t');
                case TEXT -> text(node, value, type, def, audience);
            };
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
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
    private static String table(JsonNode node, ParameterType type, ApiDefinition def, char sep) {
        ArrayNode rows = asArray(node);
        List<String> columns = columns(rows, type, def);
        StringBuilder sb = new StringBuilder();
        boolean scalars = columns.isEmpty();
        appendRow(sb, scalars ? List.of("value") : columns, sep);
        for (JsonNode row : rows) {
            List<String> cells = new ArrayList<>();
            if (scalars) cells.add(cell(row));
            else for (String c : columns) cells.add(cell(row.get(c)));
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

    private static String text(JsonNode node, @Nullable Object value, ParameterType type, ApiDefinition def,
                               Audience audience) {
        if (value instanceof CharSequence cs) return cs.toString();
        if (node.isNull()) return "";
        if (node.isValueNode()) return node.asText();
        if (node.isObject()) {
            List<String[]> lines = new ArrayList<>();
            node.fields().forEachRemaining(e -> lines.add(new String[]{e.getKey(), cell(e.getValue())}));
            if (audience == Audience.PROGRAM) return join(lines, "\t");
            int w = lines.stream().mapToInt(l -> l[0].length()).max().orElse(0) + 1;
            StringBuilder sb = new StringBuilder();
            for (String[] l : lines) sb.append(pad(l[0] + ":", w)).append("  ").append(l[1]).append('\n');
            return sb.toString();
        }
        ArrayNode rows = (ArrayNode) node;
        List<String> columns = columns(rows, type, def);
        if (columns.isEmpty()) {   // scalars, or items that are not objects: one per line
            StringBuilder sb = new StringBuilder();
            for (JsonNode row : rows) sb.append(cell(row)).append('\n');
            return sb.toString();
        }
        List<String[]> lines = new ArrayList<>();
        for (JsonNode row : rows) {
            String[] cells = new String[columns.size()];
            for (int i = 0; i < cells.length; i++) cells[i] = cell(row.get(columns.get(i)));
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
    private static List<String> columns(ArrayNode rows, ParameterType type, ApiDefinition def) {
        Set<String> cols = new LinkedHashSet<>();
        ParameterType t = def.resolve(type);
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

    /** A value in one cell: scalars as text, nested values as compact JSON, null as nothing. */
    private static String cell(@Nullable JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) return "";
        if (v.isValueNode()) return v.asText();
        try {
            return JSON.writeValueAsString(v);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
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
