package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * What every adapter does to the arguments of a call before it checks them ({@link ArgumentValidator})
 * and hands them to the executor, so that an executor gets the same values from every transport:
 * <ul>
 *   <li>{@code null} for a parameter that need not be given and does not {@link Parameter#allowNull()} means
 *       "not given": the key is dropped, in every {@link Validation} mode;</li>
 *   <li>in {@link Validation#STRICT}, a JSON number or boolean where a string is declared becomes its text:
 *       {@code 5} → {@code "5"}, {@code 1.5} → {@code "1.5"}, {@code true} → {@code "true"};</li>
 *   <li>in {@link Validation#STRICT} and {@link Validation#LENIENT}, an enum value given in another case or
 *       as a synonym becomes its canonical spelling ({@link StringType#enumCaseInsensitive()},
 *       {@link StringType#enumSynonyms()});</li>
 *   <li>in {@link Validation#STRICT} and {@link Validation#LENIENT}, a single value that came as JSON where a
 *       list or array that {@code acceptSingle()} is declared becomes a list of it ({@link ListParam#acceptSingle()},
 *       {@link ArrayType#acceptSingle()});</li>
 *   <li>in {@link Validation#STRICT} and {@link Validation#LENIENT}, a whole JSON number where an integer is
 *       declared becomes an {@link Integer} (a {@link Long} beyond its range), as {@code 1} arrives:
 *       {@code 1.0} → {@code 1}, {@code 1e2} → {@code 100} ({@link #integral});</li>
 *   <li>in every mode, a parameter that is not given (or {@code null}, which means the same) gets its declared
 *       default ({@link #defaultOf}): as a JSON value, or as text in a {@link TextArguments} map, as the CLI's
 *       executor gets every argument.</li>
 * </ul>
 * Values are changed only where they fit; anything else is left for the validator to report. Text forms
 * (JSON text from the CLI for an object, say) are not parsed: the CLI still hands over text.
 * See {@code doc/features/argument-validation.adoc}.
 */
public final class Arguments {

    private Arguments() {}

    /**
     * The arguments as the executor gets them; the input map is not changed. All arguments count as JSON
     * values, unless the map is {@link TextArguments}; see {@link #prepare(ApiDefinition, Operation, Map, Validation, Predicate)}.
     */
    public static Map<String, Object> prepare(ApiDefinition def, Operation op, Map<String, ?> args, Validation mode) {
        boolean text = TextArguments.isText(args);
        return prepare(def, op, args, mode, key -> text);
    }

    /**
     * The arguments as the executor gets them; the input map is not changed.
     *
     * @param fromText whether the argument of this key came from a transport that has only text (the CLI; REST
     *                 path, query, header and cookie values): a single value is not taken for a list there,
     *                 since its text may be the JSON of one
     */
    public static Map<String, Object> prepare(ApiDefinition def, Operation op, Map<String, ?> args, Validation mode,
                                              Predicate<String> fromText) {
        boolean textDefaults = TextArguments.isText(args);
        // the same kind of map, so that the text mark and the defaulted keys stay
        ArgumentMap out = textDefaults ? new TextArguments(args) : new ArgumentMap(args);
        for (Parameter p : def.paramsOf(op)) {
            String key = ArgumentValidator.keyOf(p);
            if (out.containsKey(key) && out.get(key) == null && !p.allowNull() && !p.required()) out.remove(key);
            if (!out.containsKey(key)) {
                // not given: the declared default, in every mode; as text where the executor gets text (the CLI)
                Object dflt = defaultOf(def, p);
                if (dflt == null) continue;
                out.putDefault(key, textDefaults ? textForm(p, dflt) : dflt);
                if (textDefaults || mode == Validation.OFF) continue;
            }
            Object v = out.get(key);
            if (v == null) continue;
            if (mode == Validation.OFF) continue;
            boolean json = !fromText.test(key);
            boolean defaulted = out.defaulted().contains(key);
            Object prepared = switch (p) {
                case SingleParam sp -> value(def, sp.type(), v, mode, json);
                case PositionalParam pp -> value(def, pp.type(), v, mode, json);
                case ListParam lp -> v instanceof Collection<?> c ? items(def, lp.itemType(), c, mode, json)
                        : lp.acceptSingle() && json && !(v instanceof Object[]) ? single(items(def, lp.itemType(), List.of(v), mode, json))
                        : v;
                default -> v;
            };
            if (defaulted) out.putDefault(key, prepared);
            else out.put(key, prepared);
        }
        return out;
    }

    /**
     * The keys of these arguments that the caller gave: all but those {@link #prepare} filled in from a declared
     * default. An executor that must tell "the user asked for 5" from "5 because nothing was given" asks this:
     * {@code Arguments.given(args).contains("cardLevels")}. For a map that does not know (a plain copy of the
     * arguments, or a direct {@code execute} call with no adapter in front), every key counts as given.
     */
    public static java.util.Set<String> given(Map<String, ?> args) {
        java.util.Set<String> given = new java.util.LinkedHashSet<>(args.keySet());
        given.removeAll(defaulted(args));
        return given;
    }

    /** The keys {@link #prepare} filled in from a declared default; empty for a map that does not know. */
    public static java.util.Set<String> defaulted(Map<String, ?> args) {
        return args instanceof ArgumentMap marked ? marked.defaulted() : java.util.Set.of();
    }

    /** Whether the argument of {@code key} is there only because of its declared default. */
    public static boolean isDefaulted(Map<String, ?> args, String key) {
        return defaulted(args).contains(key);
    }

    /**
     * An executor's {@code BAD_ARGUMENT}, with each placeholder that names a defaulted argument followed by its
     * default: {@code {cardLevels} must not be more than {levels}} reads {@code --cardLevels (default 5) must not be
     * more than --levels} when the caller gave only {@code --levels}, so that the caller learns where the 5 came
     * from. The adapters call it on what the executor returns; any other error, and a violation without such a
     * placeholder, come back as they are. A placeholder already followed by {@code (default} is left alone.
     *
     * @param args the arguments the executor got ({@link #prepare}d)
     */
    public static com.calpano.uniapi.model.core.OperationError markDefaults(
            com.calpano.uniapi.model.core.OperationError error, Map<String, ?> args) {
        if (!(error instanceof ArgumentErrors errors)) return error;
        java.util.Set<String> defaulted = defaulted(args);
        if (defaulted.isEmpty()) return error;
        List<Violation> marked = new ArrayList<>();
        boolean changed = false;
        for (Violation v : errors.violations()) {
            String message = v.message();
            if (v.hasPlaceholders()) {
                for (String name : v.parameters()) {
                    if (!defaulted.contains(name) || args.get(name) == null) continue;
                    String placeholder = Violation.placeholder(name);
                    String withDefault = placeholder + " (default " + showDefault(args.get(name)) + ")";
                    StringBuilder sb = new StringBuilder();
                    int from = 0, at;
                    while ((at = message.indexOf(placeholder, from)) >= 0) {
                        int end = at + placeholder.length();
                        sb.append(message, from, end);
                        if (!message.startsWith(" (default ", end)) sb.append(withDefault.substring(placeholder.length()));
                        from = end;
                    }
                    sb.append(message.substring(from));
                    message = sb.toString();
                }
            }
            if (!message.equals(v.message())) changed = true;
            marked.add(new Violation(v.parameter(), v.path(), v.rule(), message, v.parameters()));
        }
        return changed ? errors.withViolations(marked) : error;
    }

    /**
     * The default of a parameter, as a JSON value: its own {@link Parameter#defaultValue()}, else, for a single or
     * positional parameter, its type's ({@link ParameterType#defaultValue()}); null for none.
     */
    public static @Nullable Object defaultOf(ApiDefinition def, Parameter p) {
        if (p.defaultValue() != null) return p.defaultValue();
        ParameterType type = switch (p) {
            case SingleParam sp -> sp.type();
            case PositionalParam pp -> pp.type();
            default -> null;
        };
        if (type == null) return null;
        try {
            return def.resolve(type).defaultValue();
        } catch (IllegalArgumentException unresolvable) {
            return null;
        }
    }

    /**
     * A default as help and messages show it: a plain word or number as it is ({@code grid}, {@code 5},
     * {@code @red}, {@code not-pinned}), any other string quoted as a JSON string ({@code "."}, {@code ""},
     * {@code "a b"}), a list of such items joined with {@code , }, and anything else as JSON.
     */
    public static String showDefault(Object value) {
        if (value instanceof Collection<?> c && c.stream().noneMatch(i -> i instanceof Map || i instanceof Collection))
            return String.join(", ", c.stream().map(Arguments::showDefault).toList());
        if (value instanceof String s) return s.matches(PLAIN_WORD) ? s : ArgumentValidator.show(s);
        if (value instanceof Number || value instanceof Boolean) return textOf(value);
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    /** A word or number that reads as itself in a sentence: letters, digits, {@code _ - @ +}, and inner dots. */
    private static final String PLAIN_WORD = "[\\p{L}\\p{N}_@+-]+(?:\\.[\\p{L}\\p{N}_@+-]+)*";

    /** A default as the CLI would have given it: the text of a scalar, a list of texts, else JSON text. */
    private static Object textForm(Parameter p, Object value) {
        if (p instanceof ListParam && value instanceof Collection<?> c) {
            List<Object> texts = new ArrayList<>();
            for (Object item : c) texts.add(scalarText(item));
            return texts;
        }
        return scalarText(value);
    }

    private static String scalarText(Object value) {
        if (value instanceof String s) return s;
        if (value instanceof Number || value instanceof Boolean) return textOf(value);
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    /** The text a JSON number or boolean stands for: {@code 5}, {@code 1.5}, {@code 100000000000000000000}, {@code true}. */
    public static String textOf(Object value) {
        return switch (value) {
            case Double d when Double.isFinite(d) -> new BigDecimal(Double.toString(d)).toPlainString();
            case Float f when Float.isFinite(f) -> new BigDecimal(Float.toString(f)).toPlainString();
            case BigDecimal bd -> bd.toPlainString();
            case BigInteger bi -> bi.toString();
            default -> String.valueOf(value);
        };
    }

    private static @Nullable Object value(ApiDefinition def, ParameterType declared, @Nullable Object value, Validation mode,
                                          boolean json) {
        if (value == null) return null;
        ParameterType type;
        try {
            type = def.resolve(declared);
        } catch (IllegalArgumentException unresolvable) {
            return value;
        }
        return switch (type) {
            case StringType st -> {
                Object v = value;
                if (mode == Validation.STRICT && (v instanceof Number || v instanceof Boolean)) v = textOf(v);
                if (v instanceof String s) {
                    String canonical = Enums.canonical(st, s);
                    // a JSON true that is no value of the enum stays the boolean, which the validator refuses as
                    // "got the boolean true", not "got \"true\"" (decided 2026-12-12, round-33 feedback)
                    if (canonical == null && v != value) yield value;
                    yield canonical != null ? canonical : s;
                }
                yield v;
            }
            case SecretType ignored when mode == Validation.STRICT && (value instanceof Number || value instanceof Boolean) ->
                    textOf(value);
            case com.calpano.uniapi.model.param.IntegerType ignored -> integral(value);
            case ArrayType at when value instanceof Collection<?> c -> items(def, at.items(), c, mode, json);
            case ArrayType at when at.acceptSingle() && json && !(value instanceof Object[]) ->
                    single(items(def, at.items(), List.of(value), mode, json));
            case ObjectType ot when value instanceof Map<?, ?> m -> {
                Map<Object, Object> out = new LinkedHashMap<>();
                m.forEach((k, item) -> {
                    ParameterType t = ot.properties().get(String.valueOf(k));
                    out.put(k, t == null ? item : value(def, t, item, mode, json));
                });
                yield out;
            }
            default -> value;
        };
    }

    /**
     * A JSON number that is whole, {@code 1.0} or {@code 1e2}, as the integer it is: an {@link Integer} where it fits,
     * else a {@link Long}, as a JSON {@code 1} arrives; anything else as it is, for the validator to judge ({@code 1.5},
     * text, a number beyond 64 bits). An executor that reads an integer never gets {@code 1.0}. Decided 2026-12-12
     * (round-27 feedback).
     */
    static Object integral(Object value) {
        BigDecimal n = switch (value) {
            case Double d when Double.isFinite(d) -> BigDecimal.valueOf(d);
            case Float f when Float.isFinite(f) -> new BigDecimal(f.toString());
            case BigDecimal bd -> bd;
            case BigInteger bi -> new BigDecimal(bi);
            default -> null;
        };
        if (n == null) return value;
        if (n.signum() != 0 && n.stripTrailingZeros().scale() > 0) return value;
        if (n.compareTo(BigDecimal.valueOf(Long.MIN_VALUE)) < 0 || n.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0)
            return value;
        long l = n.longValueExact();
        return l == (int) l ? (Object) (int) l : (Object) l;
    }

    /** A single value wrapped for a list, marked so that the validator reports it without an index. */
    private static List<Object> single(List<Object> wrapped) {
        return new SingleValueList(wrapped);
    }

    private static List<Object> items(ApiDefinition def, ParameterType itemType, Collection<?> c, Validation mode,
                                      boolean json) {
        List<Object> out = new ArrayList<>(c.size());
        for (Object item : c) out.add(value(def, itemType, item, mode, json));
        return out;
    }
}
