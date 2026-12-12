package com.calpano.uniapi.validation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * "Did you mean …?": the names that look like a misspelling of what was typed. The validator's {@code unknown}
 * violation (REST, MCP) and the CLI (unknown options and commands) share it, so that every transport suggests
 * the same names. See {@code doc/features/cli-customisation.adoc}.
 */
public final class Suggestions {

    private Suggestions() {}

    /**
     * The candidates that look like a misspelling of {@code name}, in the candidates' order. Leading dashes
     * are ignored on both sides, so {@code --pth} finds {@code --path}, and so are case and white space, so
     * {@code notpinned} finds {@code not pinned}. A candidate is similar when it
     * <ul>
     *   <li>differs only in case ({@code findfiles} → {@code findFiles});</li>
     *   <li>starts with what was typed, from three characters on ({@code find} → {@code findFiles});</li>
     *   <li>is one edit away (an insertion, a deletion, a substitution, or a swap of neighbours:
     *       {@code pth} → {@code path}, {@code statsu} → {@code status});</li>
     *   <li>is two edits away, where what was typed has six characters or more and the same first letter;</li>
     *   <li>is three edits away, where it has ten characters or more and the same first letter;</li>
     *   <li>where none of these is found, is a name that what was typed abbreviates: its letters in order,
     *       the same first letter, three or more ({@code qty} → {@code quantity}); up to three such names.</li>
     * </ul>
     * Never by edits alone where they are as many as the shorter word has characters ({@code Z} is not a
     * misspelling of {@code A}), nor, for what is shorter than four characters, with another first letter
     * ({@code get} is not a misspelling of {@code set}).
     * So {@code bogus} suggests nothing for {@code focus}, two edits away but with another first letter and
     * short; an unrelated name gets no suggestion.
     * <p>Decided 2026-12-12 (round-25 feedback): what differs only in case is named alone ({@code Issues} →
     * {@code issues}, not also {@code issue}); for what was typed with two characters or fewer only that, or a swap
     * of its two ({@code lx} → {@code xl}), is suggested; and a suggestion that needs a substitution needs fewer
     * edits than half of what was typed ({@code xs} is not told {@code XL}, the opposite size; {@code rad} is still
     * told {@code red}).
     * <p>Decided 2026-12-12 (round-34 feedback): a name with an {@code s} more than what was typed is suggested for
     * what was typed with two characters or fewer too, the plural for the singular ({@code id} → {@code ids}); longer
     * names found it already, as a name that starts with what was typed.
     */
    public static List<String> similar(String name, Collection<String> candidates) {
        String bare = bare(name);
        List<String> found = new ArrayList<>();
        if (bare.isEmpty()) return found;
        // the same but for case: that one, alone (round-25 feedback)
        for (String c : candidates) if (bare(c).equals(bare)) found.add(c);
        if (!found.isEmpty()) return found;
        for (String c : candidates) {
            String cBare = bare(c);
            if (cBare.isEmpty()) continue;
            // two characters or fewer: a swap of the two only (xs is not XL, round-25 feedback), or the plural, the
            // name with an s (id is ids, round-34 feedback)
            if (bare.length() <= 2) {
                if (cBare.equals(bare + "s")) found.add(c);
                else if (bare.length() == 2 && cBare.length() == 2 && bare.charAt(0) == cBare.charAt(1)
                        && bare.charAt(1) == cBare.charAt(0))
                    found.add(c);
                continue;
            }
            if (bare.length() >= 3 && cBare.startsWith(bare)) {
                found.add(c);
                continue;
            }
            int d = distance(bare, cBare);
            boolean sameStart = bare.charAt(0) == cBare.charAt(0);
            // as many edits as the shorter word has letters is a replacement, not a misspelling (Z for A); a
            // short word needs its first letter right (get is not set)
            if (d >= Math.min(bare.length(), cBare.length())) continue;
            if (bare.length() < 4 && !sameStart) continue;
            // a substitution needs fewer edits than half of what was typed (round-25 feedback)
            if (2 * d >= bare.length() && distance(bare, cBare, false) > d) continue;
            if (d <= 1 || d == 2 && sameStart && bare.length() >= 6 || d == 3 && sameStart && bare.length() >= 10)
                found.add(c);
        }
        if (found.isEmpty()) found.addAll(abbreviated(bare, candidates));
        return found;
    }

    /** At most this many names an abbreviation suggests; more say nothing, being a guess among many. */
    static final int MAX_ABBREVIATED = 3;

    /**
     * The candidates that what was typed abbreviates, where nothing is similar otherwise: three characters or more,
     * the same first letter, its letters in order in the candidate, and at least a quarter of the candidate's length
     * ({@code qty} → {@code quantity}, {@code maxRes} → {@code maxResults}; {@code cnt} is too short for
     * {@code containerName}). Decided 2026-12-11 (round-8 feedback). Where it abbreviates two or three names, all of
     * them, in the candidates' order ({@code rvw} → {@code reviewType, reviewer}): which is meant cannot be told, and
     * naming both helps more than naming none (decided 2026-12-11, round-9 feedback; round 8 named none). More than
     * {@value #MAX_ABBREVIATED}: none.
     */
    private static List<String> abbreviated(String bare, Collection<String> candidates) {
        if (bare.length() < 3) return List.of();
        List<String> found = new ArrayList<>();
        for (String c : candidates) {
            String cBare = bare(c);
            if (cBare.length() <= bare.length() || cBare.charAt(0) != bare.charAt(0)) continue;
            if (bare.length() * 4 < cBare.length() || !isSubsequence(bare, cBare)) continue;
            found.add(c);
        }
        return found.size() > MAX_ABBREVIATED ? List.of() : found;
    }

    private static boolean isSubsequence(String part, String whole) {
        int i = 0;
        for (int j = 0; j < whole.length() && i < part.length(); j++) if (whole.charAt(j) == part.charAt(i)) i++;
        return i == part.length();
    }

    /**
     * What an unknown operation is told, the same on every transport: {@code Unknown operation "vew"; did you
     * mean view?}, with a suggestion only for a similar name. The CLI, the REST route
     * {@code POST /api/operations/{name}} and MCP's {@code tools/call} say it.
     */
    public static String unknownOperation(String name, Collection<String> operations) {
        String suggestion = didYouMean(name, operations);
        return "Unknown operation " + ArgumentValidator.show(name) + (suggestion.isEmpty() ? "" : "; " + suggestion);
    }

    /** {@code did you mean a, b?}, or the empty string when there is no similar name. */
    public static String didYouMean(String name, Collection<String> candidates) {
        List<String> similar = similar(name, candidates);
        return similar.isEmpty() ? "" : "did you mean " + String.join(", ", similar) + "?";
    }

    private static String bare(String name) {
        return name.toLowerCase(Locale.ROOT).replaceFirst("^-+", "").replaceAll("\\s+", "");
    }

    /** Edits from one to the other: insertions, deletions, substitutions, and swaps of neighbours. */
    public static int distance(String a, String b) {
        return distance(a, b, true);
    }

    /** {@link #distance(String, String)}, without substitutions where {@code substitutions} is false. */
    static int distance(String a, String b, boolean substitutions) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : substitutions ? 1 : 2;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1))
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
            }
        }
        return d[a.length()][b.length()];
    }
}
