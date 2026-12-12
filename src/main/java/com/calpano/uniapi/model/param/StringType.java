package com.calpano.uniapi.model.param;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
/**
 * A UTF-8 string value with optional length bounds, a regex {@link #pattern()}, a semantic
 * {@link #format()} hint (e.g. {@code "date"}, {@code "email"}, {@code "uri"}), and an
 * allow-list of {@link #enumValues()} that enables tab-completion in CLI and enum validation in MCP.
 */
public non-sealed interface StringType extends ScalarType {
    @Nullable Integer minLength();
    @Nullable Integer maxLength();
    @Nullable String pattern();
    /**
     * What the {@link #pattern()} means, for people and models: a noun phrase that completes
     * "must be …", such as {@code "a lowercase name (a-z, 0-9 and -)"}. Argument validation says it
     * instead of the regular expression. {@code null} when the pattern is not described.
     */
    default @Nullable String patternDescription() { return null; }
    /** Semantic format hint: "date", "date-time", "email", "uri", "uuid". */
    @Nullable String format();
    /** The allowed values, each in its canonical spelling, the one an executor gets. */
    List<String> enumValues();
    /**
     * Whether a value matches {@link #enumValues()} (and {@link #enumSynonyms()}) regardless of case:
     * {@code "PRO"} is accepted for {@code "pro"}, and the executor gets {@code "pro"}.
     */
    default boolean enumCaseInsensitive() { return false; }
    /**
     * Other spellings of enum values: synonym → canonical value, which is one of {@link #enumValues()}.
     * A synonym is accepted, and the executor gets the canonical value. Empty when there are none.
     */
    default Map<String, String> enumSynonyms() { return Map.of(); }
    /**
     * Whether a value must contain a character that is not white space: {@code ""} and {@code "  "} are
     * rejected. JSON Schema says it with {@code pattern: "\S"} where the type has no other pattern, and
     * always with {@code x-uniapi-not-blank: true}.
     */
    default boolean notBlank() { return false; }
    /**
     * A prefix that may be left out of an enum value or synonym that has it: with {@code "@"}, {@code red} is
     * accepted for {@code @red}, and the executor gets the canonical value. It is never added: {@code @none} is
     * not accepted for {@code none}. A rule instead of a synonym per value; schemas spell out what it accepts.
     * {@code null}, the default: no such rule. (Decided 2026-12-11, round-6 feedback; it was left out or added
     * before.)
     */
    default @Nullable String enumOptionalPrefix() { return null; }
    /**
     * The enum values the {@link #enumOptionalPrefix()} rule applies to, in their canonical spelling, each with the
     * prefix; empty, the default, for all of them that have it. With {@code enumValues("@red", "@blue", "@auto").optionalPrefix("@", "@red", "@blue")}
     * {@code red} is accepted for {@code @red}, and {@code auto} is not accepted for {@code @auto}.
     */
    default List<String> enumOptionalPrefixValues() { return List.of(); }
    /** The value a parameter of this type gets when it is not given; see {@link ParameterType#defaultValue()}. */
    @Override default @Nullable String defaultValue() { return null; }

    @Override StringType withDescription(@Nullable String description);
}
