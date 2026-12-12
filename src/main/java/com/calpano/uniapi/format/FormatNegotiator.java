package com.calpano.uniapi.format;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ResultFormat;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Chooses the format of a result from what the caller accepts, for every transport: REST passes its
 * {@code Accept} header, the CLI and MCP name one format.
 *
 * <ol>
 *   <li>For each format, the most specific media range that matches it counts:
 *       {@code text/csv} before {@code text/*} before {@code *}{@code /*}; its {@code q} is the format's.</li>
 *   <li>A format whose {@code q} is 0 is not acceptable.</li>
 *   <li>The highest {@code q} wins; on a tie, the format declared first, so the API's own preference decides.</li>
 * </ol>
 */
public final class FormatNegotiator {

    /** One entry of an {@code Accept} header. */
    public record MediaRange(String type, String subtype, double q) {
        boolean matches(String mediaType) {
            int slash = mediaType.indexOf('/');
            String t = mediaType.substring(0, slash), s = mediaType.substring(slash + 1);
            return (type.equals("*") || type.equals(t)) && (subtype.equals("*") || subtype.equals(s));
        }

        int specificity() {
            return type.equals("*") ? 0 : subtype.equals("*") ? 1 : 2;
        }
    }

    private FormatNegotiator() {}

    /**
     * The format to answer an {@code Accept} header with; empty when none is acceptable.
     * No header, or a blank one, accepts anything: the first format.
     */
    public static Optional<ResultFormat> negotiate(@Nullable String accept, List<ResultFormat> formats) {
        if (formats.isEmpty()) return Optional.empty();
        if (accept == null || accept.isBlank()) return Optional.of(formats.get(0));
        List<MediaRange> ranges = parseAccept(accept);
        if (ranges.isEmpty()) return Optional.of(formats.get(0));   // nothing parseable: as if absent

        ResultFormat best = null;
        double bestQ = 0;
        for (ResultFormat f : formats) {
            MediaRange match = null;
            for (MediaRange r : ranges)
                if (r.matches(f.mediaType()) && (match == null || r.specificity() > match.specificity())) match = r;
            if (match != null && match.q() > bestQ) {
                best = f;
                bestQ = match.q();
            }
        }
        return Optional.ofNullable(best);
    }

    /** The format with this name, as {@code --format csv} or an MCP {@code format} argument give it. */
    public static Optional<ResultFormat> byName(String name, List<ResultFormat> formats) {
        String n = name.strip().toLowerCase(Locale.ROOT);
        return formats.stream().filter(f -> f.name().equals(n)).findFirst();
    }

    /**
     * Whether {@code value} names {@code format}: its name, or its media type without parameters, in any case and
     * without surrounding white space: {@code "json"}, {@code " Application/JSON "}, {@code "application/json;
     * charset=utf-8"}. REST and MCP drop a {@code format} argument that names the one format of a result so. Decided
     * 2026-12-12 (round-33 feedback): {@code "application/json; charset=utf-8"} was refused while {@code
     * "application/json"} was taken.
     */
    public static boolean names(ResultFormat format, String value) {
        String v = value.strip();
        if (v.isEmpty()) return false;
        return v.equalsIgnoreCase(format.name()) || Formats.normalize(v).equals(Formats.normalize(format.mediaType()));
    }

    /**
     * What a {@code format} argument (or query parameter) that the operation does not take is told about the formats
     * there are, as REST and MCP note it alike: where the result has one format, that one, and that the one asked for is
     * not available, the value quoted ({@code "csv" is not available: the result has one format, json
     * (application/json)}); where it has several, to choose with the {@code Accept} header; where it has none, {@code
     * purge has no result to format}. A value that is no string is shown as JSON shows it ({@code 5}, {@code an
     * object}). Decided 2026-12-11 (round-8 feedback) for REST; MCP words it so since 2026-12-12 (round-33 feedback),
     * where it said {@code the result has one format, json, so there is no format argument}, without the value.
     */
    public static String advice(com.calpano.uniapi.model.core.Operation operation, @Nullable Object asked) {
        com.calpano.uniapi.model.core.OperationResult result = operation.result();
        if (result == null) return operation.name() + " has no result to format";
        List<ResultFormat> formats = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (ResultFormat f : result.formats()) if (seen.add(Formats.normalize(f.mediaType()))) formats.add(f);
        boolean blank = asked == null || asked instanceof String s && s.isBlank();
        boolean offered = !blank && asked instanceof String s && formats.stream().anyMatch(f -> names(f, s));
        String shown = blank ? "" : asked instanceof String s
                ? com.calpano.uniapi.validation.ArgumentValidator.show(s.strip())
                : com.calpano.uniapi.validation.ArgumentValidator.show(asked);
        if (formats.size() == 1) {
            String one = "the result has one format, " + formats.get(0).name() + " (" + formats.get(0).mediaType() + ")";
            return blank || offered ? one + ", so there is nothing to choose" : shown + " is not available: " + one;
        }
        String accept = "choose the result format with the Accept header: " + String.join(", ",
                formats.stream().map(ResultFormat::mediaType).toList());
        return blank || offered ? accept : shown + " is not one of its formats; " + accept;
    }

    /** Parses an {@code Accept} header, skipping entries that are not media ranges. */
    public static List<MediaRange> parseAccept(String accept) {
        List<MediaRange> ranges = new ArrayList<>();
        for (String part : accept.split(",")) {
            String[] params = part.split(";");
            String mt = Formats.normalize(params[0]);
            if (mt.equals("*")) mt = "*/*";
            int slash = mt.indexOf('/');
            if (slash <= 0 || slash == mt.length() - 1) continue;
            String type = mt.substring(0, slash), subtype = mt.substring(slash + 1);
            if (type.equals("*") && !subtype.equals("*")) continue;
            double q = 1;
            for (int i = 1; i < params.length; i++) {
                String p = params[i].trim();
                if (p.startsWith("q=") || p.startsWith("Q=")) {
                    try {
                        q = Math.max(0, Math.min(1, Double.parseDouble(p.substring(2).trim())));
                    } catch (NumberFormatException e) {
                        q = 0;
                    }
                }
            }
            ranges.add(new MediaRange(type, subtype, q));
        }
        return ranges;
    }
}
