package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.param.StringType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * How a string matches the {@code enum} of a {@link StringType}: exactly, or regardless of case when it
 * is {@link StringType#enumCaseInsensitive()}, or as one of its {@link StringType#enumSynonyms()}. The
 * validator, the REST argument parser and {@link Arguments#prepare} share it, so that they agree.
 */
public final class Enums {

    private Enums() {}

    /**
     * The canonical enum value {@code value} stands for: itself if it is one, else the value it matches
     * regardless of case (when allowed) or as a synonym; {@code null} if it matches none. Also {@code value}
     * itself when the type has no enum.
     */
    public static @Nullable String canonical(StringType st, String value) {
        String found = matching(st, value);
        if (found != null || st.enumOptionalPrefix() == null || value.isEmpty()) return found;
        // the prefix rule: a spelling that has the prefix may leave it out (red for @red); it is never added, so
        // @none is not none, and @@red is not @red
        String canonical = matching(st, st.enumOptionalPrefix() + value);
        return canonical != null && prefixApplies(st, canonical) ? canonical : null;
    }

    /** Whether the optional prefix rule applies to this canonical value ({@link StringType#enumOptionalPrefixValues()}). */
    static boolean prefixApplies(StringType st, String canonical) {
        return st.enumOptionalPrefix() != null
                && (st.enumOptionalPrefixValues().isEmpty() || st.enumOptionalPrefixValues().contains(canonical));
    }

    private static @Nullable String matching(StringType st, String value) {
        if (st.enumValues().isEmpty() || st.enumValues().contains(value)) return value;
        String synonym = st.enumSynonyms().get(value);
        if (synonym != null) return synonym;
        if (!st.enumCaseInsensitive()) return null;
        for (String v : st.enumValues()) if (v.equalsIgnoreCase(value)) return v;
        for (Map.Entry<String, String> e : st.enumSynonyms().entrySet())
            if (e.getKey().equalsIgnoreCase(value)) return e.getValue();
        return null;
    }

    /**
     * How the optional prefix rule reads: {@code the @ may be left out}, where it applies to every enum value that
     * has the prefix; else {@code the @ may be left out of @red and @blue}, a long list abbreviated
     * ({@link #listAnd}). Null for no rule.
     */
    public static @Nullable String prefixRule(StringType st) {
        String prefix = st.enumOptionalPrefix();
        if (prefix == null) return null;
        String rule = "the " + prefix + " may be left out";
        List<String> prefixed = st.enumValues().stream().filter(v -> v.startsWith(prefix)).toList();
        List<String> only = st.enumOptionalPrefixValues();
        if (only.isEmpty() || only.containsAll(prefixed)) return rule;
        return rule + " of " + listAnd(only);
    }

    /** More values than this are abbreviated in messages: the first {@value #SHOWN_VALUES}, then how many others. */
    public static final int MAX_VALUES = 12;
    /** How many values an abbreviated list shows. */
    public static final int SHOWN_VALUES = 8;

    /** {@code a, b, c}; more than {@value #MAX_VALUES} as {@code a, b, … h and 12 others}. */
    public static String list(List<String> values) {
        if (values.size() <= MAX_VALUES) return String.join(", ", values);
        return String.join(", ", values.subList(0, SHOWN_VALUES)) + " and " + (values.size() - SHOWN_VALUES) + " others";
    }

    /** {@code a, b and c}; more than {@value #MAX_VALUES} as {@code a, b, … h and 12 others}. */
    public static String listAnd(List<String> values) {
        return values.size() <= MAX_VALUES ? Violation.listAnd(values) : list(values);
    }

    /**
     * The enum values in the order a message lists them: the declaration's, which the API chooses; except that a
     * summarized list ({@link #list}, more than {@value #MAX_VALUES}) of a type with an optional prefix names the
     * values without the prefix first, the special ones such as {@code none} and {@code auto}, which the summary
     * would otherwise hide behind {@code and 12 others}, while the prefix rule already says what the others look
     * like. Decided 2026-12-11 (round-7 feedback).
     */
    public static List<String> summaryOrder(StringType st) {
        List<String> values = st.enumValues();
        String prefix = st.enumOptionalPrefix();
        if (values.size() <= MAX_VALUES || prefix == null) return values;
        List<String> ordered = new ArrayList<>(values.stream().filter(v -> !v.startsWith(prefix)).toList());
        values.stream().filter(v -> v.startsWith(prefix)).forEach(ordered::add);
        return ordered;
    }

    /**
     * {@code one of a, b}, as messages list the allowed values; {@code (in any case)} when it applies, the
     * optional prefix, and the synonyms: {@code one of basic, pro (in any case), or professional for pro}.
     * Many values ({@link #list}) and synonyms ({@link #synonyms}) are summarized.
     */
    public static String allowed(StringType st) {
        StringBuilder sb = new StringBuilder("one of ").append(list(summaryOrder(st)));
        List<String> how = new ArrayList<>();
        if (st.enumCaseInsensitive()) how.add("in any case");
        if (st.enumOptionalPrefix() != null) how.add(prefixRule(st));
        if (!how.isEmpty()) sb.append(" (").append(String.join(", ", how)).append(")");
        if (!st.enumSynonyms().isEmpty()) sb.append(", or ").append(synonyms(st));
        return sb.toString();
    }

    /**
     * What a value that is none of the enum is told: {@code must be one of grid, list; got "gird"; did you mean
     * grid?}, the suggestion from {@link #suggestions}, compared ignoring case and white space.
     *
     * @param secret whether the value must not be shown; then neither it nor a suggestion is
     */
    public static String violation(StringType st, String value, boolean secret) {
        return violation(st, List.of(value), secret);
    }

    /**
     * {@link #violation(StringType, String, boolean)} for several values at once, as the items of one list that
     * came as text are told: {@code must be one of A, B, C; got "Z", "Q"}, with the suggestions of all of them.
     */
    public static String violation(StringType st, List<String> values, boolean secret) {
        if (secret) return "must be " + allowed(st);
        String message = "must be " + allowed(st) + "; got "
                + String.join(", ", values.stream().map(ArgumentValidator::show).toList());
        List<String> similar = new ArrayList<>();
        for (String value : values)
            for (String s : suggestions(st, value)) if (!similar.contains(s) && similar.size() < 3) similar.add(s);
        return similar.isEmpty() ? message : message + "; did you mean " + String.join(", ", similar) + "?";
    }

    /**
     * What a value that is none of a plain list of names is told, in the words of an enum violation: {@code must be
     * one of json, text; got "jsn"; did you mean json?}. The CLI's {@code --format} and MCP's {@code format}
     * argument say it.
     */
    public static String oneOf(java.util.Collection<String> values, String value) {
        String message = "must be one of " + String.join(", ", values) + "; got " + ArgumentValidator.show(value);
        String suggestion = Suggestions.didYouMean(value, values);
        return suggestion.isEmpty() ? message : message + "; " + suggestion;
    }

    /**
     * The spellings that look like a misspelling of {@code value} ({@link Suggestions#similar}, ignoring case and
     * white space): enum values, synonyms, and the forms the prefix rule accepts; at most three, each quoted
     * where it is not one word ({@code "not pinned"}). A synonym or a form without the prefix is suggested as the
     * canonical value it stands for ({@code fial} → {@code failed} for the synonym {@code fail}, {@code gren} →
     * {@code @green}): what the executor gets and what help lists.
     */
    public static List<String> suggestions(StringType st, String value) {
        List<String> candidates = new ArrayList<>(spellings(st));
        List<String> found = new ArrayList<>();
        for (String similar : Suggestions.similar(value, candidates)) {
            // a synonym or a form the prefix rule accepts is suggested as the canonical value it stands for
            String c = st.enumValues().contains(similar) ? similar
                    : java.util.Objects.requireNonNullElse(canonical(st, similar), similar);
            String shown = c.matches("[^\\s,;?\"]+") ? c : ArgumentValidator.show(c);
            if (!found.contains(shown) && found.size() < 3) found.add(shown);
        }
        return found;
    }

    /**
     * Whether the type accepts more than its {@code enum} lists: other cases or synonyms. Its JSON Schema then
     * cannot say {@code enum} alone, or a schema-validating client would reject what the server accepts.
     */
    public static boolean acceptsMore(StringType st) {
        return !st.enumValues().isEmpty()
                && (st.enumCaseInsensitive() || !st.enumSynonyms().isEmpty() || st.enumOptionalPrefix() != null);
    }

    /**
     * Every spelling the type accepts: the enum values and the synonyms, as given, and with an
     * {@link StringType#enumOptionalPrefix()} each of them that has the prefix without it (where the rule applies
     * to its canonical value). With {@link StringType#enumCaseInsensitive()} also each in any case, which
     * {@link #anyCasePattern} spells out.
     */
    public static List<String> spellings(StringType st) {
        List<String> all = new ArrayList<>(st.enumValues());
        for (String syn : st.enumSynonyms().keySet()) if (!all.contains(syn)) all.add(syn);
        String prefix = st.enumOptionalPrefix();
        if (prefix != null) {
            for (String v : List.copyOf(all)) {
                String canonical = st.enumValues().contains(v) ? v : st.enumSynonyms().get(v);
                if (canonical == null || !v.startsWith(prefix) || !prefixApplies(st, canonical)) continue;
                String without = v.substring(prefix.length());
                if (!without.isEmpty() && !all.contains(without)) all.add(without);
            }
        }
        return all;
    }

    /** The {@link #spellings} that are not enum values: synonyms and the prefix rule's forms. */
    public static List<String> otherSpellings(StringType st) {
        List<String> others = new ArrayList<>(spellings(st));
        others.removeAll(st.enumValues());
        return others;
    }

    /**
     * A regular expression that matches exactly the {@link #spellings} in any case, written with character
     * classes ({@code ^(?:[Bb][Aa][Ss][Ii][Cc]|[Pp][Rr][Oo])$}) instead of a flag, so that every JSON Schema
     * validator reads it the same: ECMA-262, which JSON Schema prescribes, has no {@code (?i)}.
     */
    public static String anyCasePattern(StringType st) {
        StringBuilder sb = new StringBuilder("^(?:");
        boolean first = true;
        for (String v : spellings(st)) {
            if (!first) sb.append('|');
            first = false;
            v.codePoints().forEach(cp -> {
                String lower = new String(Character.toChars(Character.toLowerCase(cp)));
                String upper = new String(Character.toChars(Character.toUpperCase(cp)));
                if (!lower.equals(upper)) sb.append('[').append(lower).append(upper).append(']');
                // only ECMA-262's syntax characters are escaped: in its unicode mode, escaping others is an error
                else if ("^$\\.*+?()[]{}|/".indexOf(cp) >= 0) sb.append('\\').appendCodePoint(cp);
                else sb.appendCodePoint(cp);
            });
        }
        return sb.append(")$").toString();
    }

    /** More synonyms than this are summarized: the first {@value #SHOWN_SYNONYMS}, then how many others. */
    public static final int MAX_SYNONYMS = 4;
    /** How many synonyms a summary shows. */
    public static final int SHOWN_SYNONYMS = 3;

    /**
     * {@code professional for pro, biz for business}: the synonyms and what they stand for; more than
     * {@value #MAX_SYNONYMS} are summarized, {@code fin for finished, done for finished, ok for finished and
     * 16 other spellings}.
     */
    public static String synonyms(StringType st) {
        List<String> all = st.enumSynonyms().entrySet().stream().map(e -> e.getKey() + " for " + e.getValue()).toList();
        if (all.size() <= MAX_SYNONYMS) return String.join(", ", all);
        return String.join(", ", all.subList(0, SHOWN_SYNONYMS)) + " and " + (all.size() - SHOWN_SYNONYMS)
                + " other spellings";
    }
}
