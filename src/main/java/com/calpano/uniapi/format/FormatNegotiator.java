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
        String n = name.trim().toLowerCase(Locale.ROOT);
        return formats.stream().filter(f -> f.name().equals(n)).findFirst();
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
