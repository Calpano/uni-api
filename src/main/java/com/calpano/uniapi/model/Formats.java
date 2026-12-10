package com.calpano.uniapi.model;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.core.ResultFormat.Producer;
import com.calpano.uniapi.model.impl.core.ResultFormatImpl;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.ScalarType;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

/**
 * The formats a result can be returned in. The constants are rendered by uni-api from the value
 * the operation returns; {@link #produced(String)} declares one the operation writes itself.
 */
public final class Formats {

    /** How uni-api writes a value in a format it renders itself. */
    public enum Rendering { JSON, YAML, NDJSON, CSV, TSV, TEXT }

    // Before the constants, which are checked against them
    private static final Map<String, Rendering> RENDERINGS = Map.ofEntries(
            Map.entry("application/json", Rendering.JSON),
            Map.entry("application/yaml", Rendering.YAML),
            Map.entry("application/x-yaml", Rendering.YAML),
            Map.entry("text/yaml", Rendering.YAML),
            Map.entry("application/x-ndjson", Rendering.NDJSON),
            Map.entry("application/ndjson", Rendering.NDJSON),
            Map.entry("application/jsonl", Rendering.NDJSON),
            Map.entry("text/csv", Rendering.CSV),
            Map.entry("text/tab-separated-values", Rendering.TSV),
            Map.entry("text/plain", Rendering.TEXT));

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("application/json", "json"),
            Map.entry("application/yaml", "yaml"), Map.entry("application/x-yaml", "yaml"), Map.entry("text/yaml", "yaml"),
            Map.entry("application/x-ndjson", "ndjson"), Map.entry("application/ndjson", "ndjson"),
            Map.entry("application/jsonl", "ndjson"),
            Map.entry("text/csv", "csv"), Map.entry("text/tab-separated-values", "tsv"),
            Map.entry("text/plain", "text"), Map.entry("text/markdown", "markdown"), Map.entry("text/html", "html"),
            Map.entry("application/xml", "xml"), Map.entry("text/xml", "xml"),
            Map.entry("application/pdf", "pdf"), Map.entry("application/octet-stream", "binary"),
            Map.entry("text/event-stream", "events"),
            Map.entry("image/png", "png"), Map.entry("image/jpeg", "jpeg"), Map.entry("image/svg+xml", "svg"));

    public static final ResultFormat JSON   = rendered("application/json", "json");
    public static final ResultFormat YAML   = rendered("application/yaml", "yaml");
    /** One JSON value per line: the items of an array. */
    public static final ResultFormat NDJSON = rendered("application/x-ndjson", "ndjson");
    /** A table: an array of objects with scalar properties, or an array of scalars. Header row first. */
    public static final ResultFormat CSV    = rendered("text/csv", "csv");
    public static final ResultFormat TSV    = rendered("text/tab-separated-values", "tsv");
    /**
     * A view for people: a string as it is, an object as one {@code key: value} per line, an array of
     * objects as a table. On a CLI terminal it is aligned; in a pipe it is tab-separated, as {@code gh} does.
     */
    public static final ResultFormat TEXT   = rendered("text/plain", "text");

    private Formats() {}

    /** How uni-api renders this media type, or {@code null} when only an operation can write it. */
    public static @Nullable Rendering renderingOf(String mediaType) {
        return RENDERINGS.get(normalize(mediaType));
    }

    /**
     * The format for a media type: rendered by uni-api when it can render it, else written by the
     * operation. This is what {@code result(...).format("text/csv")} uses.
     */
    public static ResultFormat of(String mediaType) {
        String mt = normalize(mediaType);
        return renderingOf(mt) != null ? rendered(mt, nameOf(mt)) : produced(mt);
    }

    /** A format the operation writes itself, named after its media type. */
    public static ResultFormat produced(String mediaType) {
        return produced(mediaType, nameOf(mediaType));
    }

    public static ResultFormat produced(String mediaType, String name) {
        return new ResultFormatImpl(normalize(mediaType), name, Producer.OPERATION, null);
    }

    /** A format the operation writes itself, whose schema is not the result type (a CSV document is a string). */
    public static ResultFormat produced(String mediaType, String name, @Nullable ParameterType type) {
        return new ResultFormatImpl(normalize(mediaType), name, Producer.OPERATION, type);
    }

    /** A format uni-api renders, under another media type or name than the constant's. */
    public static ResultFormat rendered(String mediaType, String name) {
        return new ResultFormatImpl(normalize(mediaType), name, Producer.RENDERER, null);
    }

    /**
     * The CLI name for a media type: {@code json}, {@code csv}, {@code pdf}, … For one not in the table,
     * its subtype without {@code x-}, {@code vnd.} and a {@code +json}-style suffix:
     * {@code application/vnd.oai.openapi+json} → {@code oai-openapi}.
     */
    public static String nameOf(String mediaType) {
        String mt = normalize(mediaType);
        String known = NAMES.get(mt);
        if (known != null) return known;
        String sub = mt.substring(mt.indexOf('/') + 1);
        int plus = sub.indexOf('+');
        if (plus > 0) sub = sub.substring(0, plus);
        if (sub.startsWith("x-")) sub = sub.substring(2);
        if (sub.startsWith("vnd.")) sub = sub.substring(4);
        String name = sub.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return name.isEmpty() ? "binary" : name;
    }

    /** Lower case, without parameters such as {@code ;charset=utf-8}. */
    public static String normalize(String mediaType) {
        int semi = mediaType.indexOf(';');
        return (semi >= 0 ? mediaType.substring(0, semi) : mediaType).trim().toLowerCase(Locale.ROOT);
    }

    /** The format of a result declared without any: JSON, or {@code application/octet-stream} for binary data. */
    public static ResultFormat defaultFor(ParameterType type) {
        return type instanceof BinaryType ? produced("application/octet-stream") : JSON;
    }

    /**
     * Why uni-api cannot render this result this way, or {@code null} when it can. CSV and TSV need a
     * table: an array of objects whose properties are scalars, or an array of scalars. NDJSON needs an
     * array or a streaming result.
     */
    public static @Nullable String whyNotRenderable(Rendering rendering, OperationResult result, ApiDefinition def) {
        ParameterType type = def.resolve(result.type());
        return switch (rendering) {
            case JSON, YAML, TEXT -> type instanceof BinaryType ? "binary data is not a value to render" : null;
            case NDJSON -> type instanceof ArrayType || result.streaming() ? null : "it is not an array";
            case CSV, TSV -> {
                if (!(type instanceof ArrayType at)) yield "it is not an array";
                ParameterType item = def.resolve(at.items());
                if (item instanceof ScalarType) yield null;
                if (!(item instanceof ObjectType ot)) yield "its items are neither objects nor scalars";
                for (var e : ot.properties().entrySet())
                    if (!(def.resolve(e.getValue()) instanceof ScalarType))
                        yield "property '" + e.getKey() + "' of its items is not a scalar";
                yield null;
            }
        };
    }

    /** Whether the media type is text, so that it can go into a terminal or an MCP text item. */
    public static boolean isText(String mediaType) {
        String mt = normalize(mediaType);
        return mt.startsWith("text/") || renderingOf(mt) != null
                || mt.endsWith("+json") || mt.endsWith("+xml") || mt.endsWith("+yaml")
                || mt.equals("application/xml") || mt.equals("application/javascript") || mt.equals("image/svg+xml");
    }
}
