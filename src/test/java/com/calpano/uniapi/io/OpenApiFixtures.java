package com.calpano.uniapi.io;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The OpenAPI fixture files and their provenance records.
 *
 * <p>Next to every fixture {@code foo.yaml} / {@code foo.json} lies {@code foo.meta.ddot}, which records
 * in <a href="https://ddot.it">ddot.it</a> syntax where the file came from and under which license.
 * This class reads the subset of ddot.it those files use: one subject line
 * {@code foo.yaml ..relation.. value}, then continuation lines {@code ..relation.. value};
 * metadata after {@code ,,} is ignored.
 */
final class OpenApiFixtures {

    static final String META_SUFFIX = ".meta.ddot";

    private static final Pattern TRIPLE = Pattern.compile("^(.*?)\\s*\\.\\.(?!\\.)(.+?)(?<!\\.)\\.\\.\\s*(.*)$");

    private OpenApiFixtures() {}

    /** Fixture documents (not meta files) in {@code dir}. */
    static Stream<Path> specs(Path dir) throws IOException {
        return Files.list(dir).filter(p -> {
            String n = p.getFileName().toString();
            return n.endsWith(".yaml") || n.endsWith(".json");
        });
    }

    static Path metaFileOf(Path spec) {
        String n = spec.getFileName().toString();
        return spec.resolveSibling(n.substring(0, n.lastIndexOf('.')) + META_SUFFIX);
    }

    /** A fixture written for this project rather than fetched from a publisher: it has no source. */
    static boolean isHandWritten(Path spec) {
        return Files.exists(metaFileOf(spec)) && meta(metaFileOf(spec)).subject() != null
                && meta(metaFileOf(spec)).first("source uri").isEmpty();
    }

    /** Subject and relation → values of one {@code .meta.ddot} file. */
    record Meta(String subject, Map<String, List<String>> facts) {
        Optional<String> first(String relation) {
            List<String> v = facts.get(relation);
            return v == null || v.isEmpty() ? Optional.empty() : Optional.of(v.get(0));
        }
    }

    static Meta meta(Path metaFile) {
        List<String> lines;
        try {
            lines = Files.readAllLines(metaFile);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String subject = null;
        Map<String, List<String>> facts = new LinkedHashMap<>();
        for (String line : lines) {
            Matcher m = TRIPLE.matcher(line.strip());
            if (!m.matches()) continue;
            if (!m.group(1).isEmpty()) {
                if (subject != null && !subject.equals(m.group(1))) {
                    throw new IllegalStateException(metaFile + " describes more than one subject");
                }
                subject = m.group(1);
            }
            String object = m.group(3);
            int meta = object.indexOf(",,");
            if (meta >= 0) object = object.substring(0, meta);
            facts.computeIfAbsent(m.group(2).strip(), k -> new ArrayList<>()).add(object.strip());
        }
        return new Meta(subject, facts);
    }
}
