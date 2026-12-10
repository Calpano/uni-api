package com.calpano.uniapi.io;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Independent oracle for the OpenAPI fixtures: it decides which documents a correct importer
 * must accept, without going through swagger-parser (which the importer itself uses).
 *
 * <p>A document is validated against the official JSON Schema that the OpenAPI Initiative
 * publishes for its version (2.0, 3.0, 3.1 or 3.2), stored in {@code src/test/resources/openapi-schemas}.
 * The oracle also counts the operations a document declares, straight from its {@code paths}.
 */
public final class OpenApiOracle {

    static final Path SCHEMA_DIR = Path.of("src/test/resources/openapi-schemas");

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final ObjectMapper YAML = YAMLMapper.builder().build();
    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final Map<String, Schema> SCHEMAS = new ConcurrentHashMap<>();

    /** HTTP methods that are operations in a Path Item Object (3.2 adds {@code query}). */
    private static final Set<String> METHODS =
            Set.of("get", "put", "post", "delete", "options", "head", "patch", "trace", "query");

    private OpenApiOracle() {}

    /** The verdict for one document: its OpenAPI version and every schema violation found. */
    public record Verdict(String version, List<String> errors) {
        boolean valid() { return errors.isEmpty(); }
    }

    static JsonNode read(Path file) {
        try {
            String name = file.getFileName().toString();
            return (name.endsWith(".json") ? JSON : YAML).readTree(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** "2.0", "3.0", "3.1" or "3.2", from the document's {@code swagger} / {@code openapi} field. */
    static String majorMinor(JsonNode doc) {
        if (doc.has("swagger")) return "2.0";
        String v = doc.path("openapi").asString("");
        String[] parts = v.split("\\.");
        if (parts.length < 2) throw new IllegalArgumentException("No openapi/swagger version field: '" + v + "'");
        return parts[0] + "." + parts[1];
    }

    static Verdict validate(Path file) {
        return validate(read(file));
    }

    /** Validates an OpenAPI document given as YAML (or JSON, which is YAML too). */
    public static Verdict validateYaml(String yaml) {
        return validate(YAML.readTree(yaml));
    }

    static Verdict validate(JsonNode doc) {
        String version = majorMinor(doc);
        Schema schema = SCHEMAS.computeIfAbsent(version, OpenApiOracle::loadSchema);
        List<String> errors = schema.validate(doc).stream().map(Error::toString).toList();
        return new Verdict(version, errors);
    }

    /** Number of operations declared directly under {@code paths} (path items given by $ref are not followed). */
    static long countOperations(Path file) {
        JsonNode paths = read(file).path("paths");
        long count = 0;
        for (var item : paths.properties()) {
            for (var entry : item.getValue().properties()) {
                if (METHODS.contains(entry.getKey())) count++;
            }
            count += item.getValue().path("additionalOperations").size();
        }
        return count;
    }

    private static Schema loadSchema(String version) {
        Path file = SCHEMA_DIR.resolve("oas-" + version + "-schema.json");
        if (!Files.exists(file)) throw new IllegalArgumentException("No official schema for OpenAPI " + version);
        try (InputStream in = Files.newInputStream(file)) {
            return REGISTRY.getSchema(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
