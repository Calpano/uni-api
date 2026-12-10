package com.calpano.uniapi.io;

import com.calpano.uniapi.model.core.ApiDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Round-trip test for published OpenAPI specs: OpenAPI → UniAPI → OpenAPI → UniAPI.
 *
 * <p>{@link OpenApiOracle} decides which fixtures must work: every fixture that is valid against
 * the official OpenAPI JSON Schema of its version must
 * <ol>
 *   <li>import without error,</li>
 *   <li>yield exactly the operations its {@code paths} declare,</li>
 *   <li>re-export to an OpenAPI document at most about twice its size, and</li>
 *   <li>re-import with the same operation count.</li>
 * </ol>
 * Fixtures the oracle rejects are reported as skipped, with the schema violations as the reason;
 * so are the valid fixtures listed in {@link #KNOWN_GAPS}.
 * Where each fixture comes from is recorded next to it in a {@code .meta.ddot} file.
 */
class OpenApiMassRoundTripTest {

    static final Path DIR = Path.of("src/test/resources/openapi");

    /**
     * Valid fixtures uni-api cannot handle yet. Each is reported as skipped with its reason,
     * and the test fails once it starts working, so the entry gets removed.
     */
    static final Map<String, String> KNOWN_GAPS = Map.of();

    /**
     * Valid fixtures with an error a schema cannot see. The plain import must refuse each with this
     * message; the import with {@link ImportOptions#addMissingPathParameters()} must work.
     */
    static final Map<String, String> FAULTY = Map.of(
            "svix.json", "Operation 'v1.application.get': path /api/v1/app/{app_id} has variable 'app_id', but no path parameter of that name");

    /** All published specs; the hand-written fixtures are covered by their own tests. */
    static Stream<Path> fixtures() throws IOException {
        return OpenApiFixtures.specs(DIR)
                .filter(p -> !OpenApiFixtures.isHandWritten(p))
                .sorted();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void importExportStable(Path fixture) {
        String name = fixture.getFileName().toString();
        OpenApiOracle.Verdict verdict = OpenApiOracle.validate(fixture);
        assumeTrue(verdict.valid(), () -> name + " is not a valid OpenAPI " + verdict.version()
                + " document per the official schema, so the importer need not accept it. First violations:\n  "
                + verdict.errors().stream().limit(5).collect(Collectors.joining("\n  ")));

        long declared = OpenApiOracle.countOperations(fixture);
        ImportOptions options = ImportOptions.DEFAULT;
        String fault = FAULTY.get(name);
        if (fault != null) {
            try {
                OpenApiImporter.fromFile(fixture);
                throw new AssertionError(name + " now imports without options: remove it from FAULTY");
            } catch (IllegalArgumentException e) {
                assertThat(e).hasMessageThat().isEqualTo(fault);
            }
            options = ImportOptions.addMissingPathParameters();
        }
        String gap = KNOWN_GAPS.get(name);
        if (gap == null) {
            roundTrip(fixture, declared, options);
            return;
        }
        try {
            roundTrip(fixture, declared, options);
        } catch (AssertionError expected) {
            abort("Known gap for " + name + ": " + gap + "\n  " + expected.getMessage());
        }
        throw new AssertionError(name + " now round-trips: remove it from KNOWN_GAPS");
    }

    private static void roundTrip(Path fixture, long declared, ImportOptions options) {
        String name = fixture.getFileName().toString();

        // ── Step 1: import ────────────────────────────────────────────────
        ApiDefinition first;
        try {
            first = OpenApiImporter.fromFile(fixture, options);
        } catch (Exception e) {
            throw new AssertionError("Import failed for " + name + ": " + e.getMessage(), e);
        }
        assertWithMessage("Operations imported from " + name + " vs. declared in its paths")
                .that(countOps(first)).isEqualTo(declared);

        // ── Step 2: re-export ─────────────────────────────────────────────
        String yaml;
        try {
            yaml = OpenApiExporter.toYaml(first);
        } catch (Exception e) {
            throw new AssertionError("Export failed for " + name + ": " + e.getMessage(), e);
        }
        assertWithMessage("Re-exported YAML must have an openapi header for " + name)
                .that(yaml).contains("openapi:");
        OpenApiOracle.Verdict exported = OpenApiOracle.validateYaml(yaml);
        assertWithMessage("Re-export of " + name + " is an OpenAPI " + OpenApiExporter.OPENAPI_VERSION
                + " document, valid per the official schema")
                .that(exported.errors().stream().limit(5).toList()).isEmpty();
        assertThat(exported.version()).isEqualTo("3.1");
        long sourceSize = fixture.toFile().length();
        assertWithMessage("Re-export of " + name + " must not blow up: shared schemas stay $refs")
                .that((long) yaml.length()).isAtMost(2 * sourceSize + 4096);

        // ── Step 3: re-import ─────────────────────────────────────────────
        ApiDefinition second;
        try {
            second = OpenApiImporter.fromString(yaml);
        } catch (Exception e) {
            throw new AssertionError("Re-import failed for " + name + ": " + e.getMessage(), e);
        }
        assertWithMessage("Operation count must be stable after round-trip for " + name)
                .that(countOps(second)).isEqualTo(declared);
        assertWithMessage("Paths must survive the round trip for " + name)
                .that(routes(second)).isEqualTo(routes(first));
    }

    /** Guards against an oracle that silently rejects (or accepts) everything. */
    @Test
    void oracleSeparatesValidFromInvalid() throws IOException {
        assertThat(OpenApiOracle.validate(DIR.resolve("oai-petstore.yaml")).errors()).isEmpty();
        assertThat(OpenApiOracle.validate(DIR.resolve("oai-swagger2-uber.yaml")).errors()).isEmpty();

        Path broken = Files.createTempFile("broken-openapi", ".yaml");
        try {
            Files.writeString(broken, "openapi: 3.0.3\ninfo:\n  title: no version\npaths:\n  /x:\n    get: {}\n");
            assertThat(OpenApiOracle.validate(broken).errors()).isNotEmpty();
        } finally {
            Files.delete(broken);
        }
    }

    private static long countOps(ApiDefinition api) {
        long top = api.operations().size();
        long grouped = api.groups().stream().mapToLong(g -> g.operations().size()).sum();
        return top + grouped;
    }

    /** Method and path of every operation, by name. */
    private static Map<String, String> routes(ApiDefinition def) {
        Map<String, String> routes = new java.util.TreeMap<>();
        collectRoutes(def.operations(), def.groups(), routes);
        return routes;
    }

    private static void collectRoutes(java.util.List<com.calpano.uniapi.model.core.Operation> ops,
                                      java.util.List<com.calpano.uniapi.model.core.OperationGroup> groups,
                                      Map<String, String> into) {
        ops.forEach(op -> into.put(op.name(), com.calpano.uniapi.model.HttpPaths.methodOf(op) + " " + op.path()));
        groups.forEach(g -> collectRoutes(g.operations(), g.nested(), into));
    }
}
