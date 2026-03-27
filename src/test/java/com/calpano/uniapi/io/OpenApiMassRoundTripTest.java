package com.calpano.uniapi.io;

import com.calpano.uniapi.model.core.ApiDefinition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static com.google.common.truth.Truth.assertWithMessage;

/**
 * Round-trip smoke test for real-world OpenAPI specs:
 * OpenAPI → UniAPI → OpenAPI → UniAPI, verifying that:
 * <ol>
 *   <li>The importer does not throw on any of the fetched specs</li>
 *   <li>At least one operation survives the first import</li>
 *   <li>Re-export produces valid YAML (contains "openapi:")</li>
 *   <li>Re-import preserves the same operation count as the first import</li>
 * </ol>
 */
class OpenApiMassRoundTripTest {

    /** All *.yaml / *.json fixtures except the hand-crafted ones. */
    static Stream<Path> fixtures() throws IOException {
        Path dir = Path.of("src/test/resources/openapi");
        return Files.list(dir)
                .filter(p -> {
                    String name = p.getFileName().toString();
                    return (name.endsWith(".yaml") || name.endsWith(".json"))
                            && !name.equals("roundtrip-fixture.yaml");
                })
                .sorted();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void importExportStable(Path fixture) {
        String name = fixture.getFileName().toString();

        // ── Step 1: import ────────────────────────────────────────────────
        ApiDefinition first;
        try {
            first = OpenApiImporter.fromFile(fixture);
        } catch (Exception e) {
            throw new AssertionError("Import failed for " + name + ": " + e.getMessage(), e);
        }

        long firstOps = countOps(first);
        assertWithMessage("Expected at least 1 operation in " + name)
                .that(firstOps).isGreaterThan(0);

        // ── Step 2: re-export ─────────────────────────────────────────────
        String yaml;
        try {
            yaml = OpenApiExporter.toYaml(first);
        } catch (Exception e) {
            throw new AssertionError("Export failed for " + name + ": " + e.getMessage(), e);
        }

        assertWithMessage("Re-exported YAML must start with openapi header for " + name)
                .that(yaml).contains("openapi:");

        // ── Step 3: re-import ─────────────────────────────────────────────
        ApiDefinition second;
        try {
            second = OpenApiImporter.fromString(yaml);
        } catch (Exception e) {
            throw new AssertionError("Re-import failed for " + name + ": " + e.getMessage(), e);
        }

        long secondOps = countOps(second);
        assertWithMessage("Operation count must be stable after round-trip for " + name)
                .that(secondOps).isEqualTo(firstOps);
    }

    private static long countOps(ApiDefinition api) {
        long top = api.operations().size();
        long grouped = api.groups().stream().mapToLong(g -> g.operations().size()).sum();
        return top + grouped;
    }
}
