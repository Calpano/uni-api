package com.calpano.uniapi.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.truth.Truth.assertWithMessage;

/**
 * Every third-party file under the test resources carries a {@code .meta.ddot} provenance record
 * (source, commit, license, checksum), and the file is still exactly what was fetched.
 */
class OpenApiFixtureProvenanceTest {

    static final List<Path> DIRS = List.of(OpenApiMassRoundTripTest.DIR, OpenApiOracle.SCHEMA_DIR);

    /** Licenses that allow us to redistribute the files in this repository. */
    static final Set<String> ACCEPTED_LICENSES =
            Set.of("Apache-2.0", "MIT", "BSD-3-Clause", "CC-BY-4.0", "CC0-1.0");

    static Stream<Path> files() throws IOException {
        Stream<Path> all = Stream.empty();
        for (Path dir : DIRS) all = Stream.concat(all, OpenApiFixtures.specs(dir).toList().stream());
        return all.sorted();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("files")
    void hasProvenance(Path file) throws Exception {
        String name = file.getFileName().toString();
        Path metaFile = OpenApiFixtures.metaFileOf(file);
        assertWithMessage("Missing provenance record " + metaFile).that(Files.exists(metaFile)).isTrue();

        OpenApiFixtures.Meta meta = OpenApiFixtures.meta(metaFile);
        assertWithMessage("Subject of " + metaFile).that(meta.subject()).isEqualTo(name);
        assertWithMessage("License of " + name).that(meta.first("license").orElse(null)).isIn(ACCEPTED_LICENSES);
        assertWithMessage("License URI of " + name).that(meta.first("license uri")).isPresent();

        if (OpenApiFixtures.isHandWritten(file)) {
            assertWithMessage("Copyright of hand-written " + name).that(meta.first("copyright")).isPresent();
            return;
        }
        assertWithMessage("Collection date of " + name).that(meta.first("collected")).isPresent();
        assertWithMessage("sha256 of " + name + " (the file changed since it was fetched)")
                .that(sha256(file)).isEqualTo(meta.first("sha256").orElse(null));
    }

    @Test
    void noOrphanedRecords() throws IOException {
        for (Path dir : DIRS) {
            try (Stream<Path> metas = Files.list(dir)) {
                for (Path meta : metas.filter(p -> p.toString().endsWith(OpenApiFixtures.META_SUFFIX)).toList()) {
                    String subject = OpenApiFixtures.meta(meta).subject();
                    assertWithMessage("File described by " + meta)
                            .that(Files.exists(meta.resolveSibling(subject))).isTrue();
                }
            }
        }
    }

    private static String sha256(Path file) throws IOException, NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
}
