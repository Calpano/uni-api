package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.AnyType;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.calpano.uniapi.model.param.TypeRef;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

/**
 * Checks the arguments of a call against the operation's declaration, before an adapter calls the
 * executor. A pure function of the model and the argument map: it changes nothing and knows no
 * transport; each adapter turns the {@link Violation}s into its own error form, through
 * {@link ArgumentErrors}.
 *
 * <p>Values are checked as the transport delivers them. Text forms ({@code "5"} for an integer,
 * {@code "true"}, JSON text for an object or array) are accepted only for arguments that came from text
 * (CLI arguments; REST path, query, header and cookie values), and on every transport in
 * {@link Validation#LENIENT}. A JSON body and MCP arguments carry real JSON types.
 *
 * <p>Plain Java calls to an executor are not validated; code that wants the check calls this itself.
 * See {@code doc/features/argument-validation.adoc}.
 */
public final class ArgumentValidator {

    /** No more violations than this are collected for one call. */
    public static final int MAX_VIOLATIONS = 20;

    /** Longest value a message shows, in code points. */
    private static final int MAX_SHOWN = 40;

    private static final ObjectMapper JSON = new ObjectMapper();


    /** Compiled patterns by source; a {@link PatternSyntaxException} for one Java cannot compile. */
    private static final Map<String, Object> PATTERNS = new ConcurrentHashMap<>();

    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern IPV4 = Pattern.compile("((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)");
    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9a-fA-F:.]+");
    private static final Pattern HOST_LABEL = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$-]*");

    private ArgumentValidator() {}

    /** Checks arguments that all came as JSON values: a JSON body, MCP arguments. */
    public static List<Violation> check(ApiDefinition def, Operation op, Map<String, ?> args, Validation mode) {
        return check(def, op, args, mode, key -> false);
    }

    /**
     * Checks the arguments of a call.
     *
     * @param args     keyed by parameter name, {@code #0}, {@code #1} for unnamed positionals, as
     *                 {@link com.calpano.uniapi.executor.IExecutor} documents
     * @param fromText whether the argument of this key came from a transport that has only text, so that
     *                 {@code "5"} may stand for an integer; for such an argument a missing {@link Flag} is
     *                 {@code false}, not missing
     * @return the violations, in parameter order, then unknown arguments; at most {@link #MAX_VIOLATIONS};
     *         empty for {@link Validation#OFF}
     */
    public static List<Violation> check(ApiDefinition def, Operation op, Map<String, ?> args, Validation mode,
                                        Predicate<String> fromText) {
        if (mode == Validation.OFF) return List.of();
        Checker c = new Checker(def, mode);
        Set<String> keys = new LinkedHashSet<>();
        for (Parameter p : def.paramsOf(op)) {
            String key = keyOf(p);
            keys.add(key);
            boolean text = fromText.test(key);
            boolean secret = isSecret(def, p);
            if (!args.containsKey(key)) {
                if (p.required() && p.source() != ParameterSource.AUTH && !secret && !(p instanceof Flag && text))
                    c.add(key, key, "required", "is required");
                continue;
            }
            Object value = args.get(key);
            if (value == null) {
                // null for a parameter that need not be given means "not given"
                if (!p.allowNull() && p.required() && p.source() != ParameterSource.AUTH && !secret)
                    c.add(key, key, "type", "must not be null");
                continue;
            }
            c.parameter = key;
            c.parameterDescription = p.description();
            // half of a surrogate pair, "\ud83c": no charset can write it (decided 2026-12-12, round-30 feedback)
            List<WholeCharacters.Half> halves = WholeCharacters.find(value, key, MAX_VIOLATIONS);
            // JSON text from the CLI, --json '{"firstName":"x\ud83dy"}': the escape is whole text, the value it
            // stands for is not; checked as it will be passed on (decided 2026-12-12, round-31 feedback)
            if (halves.isEmpty() && text) {
                Object json = TextForms.toJson(def, p, value);
                if (json != value) halves = WholeCharacters.find(json, key, MAX_VIOLATIONS);
            }
            if (!halves.isEmpty()) {
                for (WholeCharacters.Half h : halves) c.add(key, h.path(), "unicode", h.message());
                if (c.full()) return c.violations;
                continue;
            }
            switch (p) {
                case Flag ignored -> c.value(com.calpano.uniapi.model.ParamBuilder.booleanType(), value, key, text, false);
                case SingleParam sp -> c.value(sp.type(), value, key, text, secret);
                case PositionalParam pp -> c.value(pp.type(), value, key, text, secret);
                case ListParam lp -> c.list(lp, value, key, text, secret);
            }
            if (c.full()) return c.violations;
        }
        if (mode == Validation.STRICT) {
            // An unknown argument is told a parameter only where its name is similar or abbreviates it. Round 9's
            // "the one required parameter that is missing" for a name like no parameter is removed (decided 2026-12-12,
            // round-23 feedback), as the CLI removed it in round 18: bcard's set {"id": "X", "prio": "B"} was told
            // key, and {"id": "X", "key": "B"} answered 200 and set nothing; cardui's cards {"bogus": 1} was told ids.
            Set<String> suggested = new LinkedHashSet<>();
            boolean listed = false;   // the parameters are listed once per error, with the first unknown argument
            for (String key : args.keySet()) {
                if (keys.contains(key)) continue;
                List<String> suggestion = new ArrayList<>(Suggestions.similar(key, keys));
                // a name already suggested for another unknown argument is not suggested again (round-9 feedback)
                suggestion.removeAll(suggested);
                // never one that is given already: {"plan": "team", "plann": "basic"} is not told plan, which would
                // only say the same again (decided 2026-12-12, round-24 feedback)
                suggestion.removeIf(k -> args.containsKey(k) && !Arguments.isDefaulted(args, k));
                suggested.addAll(suggestion);
                c.add(key, key, "unknown", unknownMessage(op.name(), key, keys, "parameters", !listed, suggestion));
                listed = true;
            }
            // counted once: a missing parameter a suggestion names is not "is required" besides (round-9 feedback)
            c.violations.removeIf(v -> isMissing(v) && suggested.contains(v.parameter()));
        }
        return c.violations;
    }

    /** Whether a violation says that a parameter is missing: {@code x: is required}. */
    public static boolean isMissing(Violation v) {
        return v.rule().equals("required") && v.path().equals(v.parameter());
    }

    /**
     * What an unknown argument is told: {@code is not a parameter of listDir; did you mean path? the parameters
     * are path, depth}, with a suggestion only for a similar name ({@link Suggestions}). The CLI says the same
     * of an unknown option, with {@code options} for {@code parameters}.
     */
    public static String unknownMessage(String operation, String given, Collection<String> known, String kind) {
        return unknownMessage(operation, given, known, kind, true);
    }

    /**
     * {@link #unknownMessage(String, String, Collection, String)}, with the list of what is known only where
     * {@code list} is true: an error with several unknown arguments lists it once, with the first.
     */
    public static String unknownMessage(String operation, String given, Collection<String> known, String kind,
                                        boolean list) {
        return unknownMessage(operation, given, known, kind, list, Suggestions.similar(given, known));
    }

    /**
     * {@link #unknownMessage(String, String, Collection, String, boolean)} with the names to suggest chosen by the
     * caller ({@code similar}, possibly empty): {@code is not a parameter of send_message; did you mean target? …}.
     */
    public static String unknownMessage(String operation, String given, Collection<String> known, String kind,
                                        boolean list, List<String> similar) {
        if (known.isEmpty()) return "is not a parameter of " + operation + ", which takes none";
        String suggestion = similar.isEmpty() ? "" : "did you mean " + String.join(", ", similar) + "?";
        // where the suggestion is all there is, the list would only repeat it
        if (!list || !similar.isEmpty() && similar.containsAll(known))
            return "is not a parameter of " + operation + (suggestion.isEmpty() ? "" : "; " + suggestion);
        // one is "the only parameter is all", not "the parameters are all"
        String listed = known.size() == 1
                ? "the only " + (kind.endsWith("s") ? kind.substring(0, kind.length() - 1) : kind) + " is "
                        + known.iterator().next()
                : "the " + kind + " are " + String.join(", ", known);
        return "is not a parameter of " + operation + "; " + (suggestion.isEmpty() ? "" : suggestion + " ") + listed;
    }

    /**
     * The violations in the order the caller gave the arguments, as the CLI orders them by its command line: each
     * where its argument's key comes in {@code keyOrder} (a JSON object's keys as sent); one about no key there (a
     * query parameter, say) after those; a missing required argument, which has no place, last. Ties keep their
     * order, which is the parameters'. REST's {@code POST /api/operations/{name}} and MCP use it. Decided 2026-12-11
     * (round-7 feedback); before, the declaration's order, then unknown arguments.
     */
    public static List<Violation> inArgumentOrder(List<Violation> violations, List<String> keyOrder) {
        List<Violation> sorted = new ArrayList<>(violations);
        sorted.sort(java.util.Comparator.comparingInt(v -> {
            int at = keyOrder.indexOf(v.parameter());
            if (at >= 0) return at;
            return v.rule().equals("required") && v.path().equals(v.parameter()) ? Integer.MAX_VALUE : keyOrder.size();
        }));
        return sorted;
    }

    /**
     * An {@link #unknownMessage} with a note right after what it says of the argument, before any suggestion or list:
     * {@code is not a parameter of listDir (the result has one format, json, so there is no format argument); the only
     * parameter is path}; {@code is not a parameter of ping, which takes none (…)} where it takes none. A message that
     * does not start so gets the note at its end. Decided 2026-12-12 (round-34 feedback): one wording.
     */
    public static String withNote(String message, String operation, String note) {
        String head = "is not a parameter of " + operation;
        if (!message.startsWith(head)) return message + " (" + note + ")";
        String rest = message.substring(head.length());
        // one wording, with parameters or without: the note in parentheses after the clause that says what the argument
        // is not, "is not a parameter of ping, which takes none (…)", "is not a parameter of tree (…); the only
        // parameter is path" (round-34 feedback; round 9 had "…, which takes none; the result has …" for the one)
        if (rest.startsWith(", which ")) {
            int end = rest.indexOf(';');
            return end < 0 ? message + " (" + note + ")"
                    : head + rest.substring(0, end) + " (" + note + ")" + rest.substring(end);
        }
        return head + " (" + note + ")" + rest;
    }

    /**
     * Checks one value against a type, as for an argument at {@code path}: the oracle test and code
     * that validates values of its own use this.
     */
    public static List<Violation> checkValue(ApiDefinition def, ParameterType type, @Nullable Object value,
                                             String path, Validation mode, boolean fromText) {
        if (mode == Validation.OFF) return List.of();
        Checker c = new Checker(def, mode);
        c.parameter = path;
        boolean secret;
        try {
            secret = def.resolve(type) instanceof SecretType;
        } catch (IllegalArgumentException unresolvable) {
            return List.of();
        }
        c.value(type, value, path, fromText, secret);
        return c.violations;
    }

    /** The key of a parameter's argument: its name, or {@code #index} for an unnamed positional. */
    public static String keyOf(Parameter p) {
        return p instanceof PositionalParam pp && pp.name().isEmpty() ? "#" + pp.index() : p.name();
    }

    private static boolean isSecret(ApiDefinition def, Parameter p) {
        ParameterType t = switch (p) {
            case SingleParam sp -> sp.type();
            case PositionalParam pp -> pp.type();
            case ListParam lp -> lp.itemType();
            case Flag ignored -> null;
        };
        if (t == null) return false;
        try {
            return def.resolve(t) instanceof SecretType;
        } catch (IllegalArgumentException unresolvable) {
            return false;
        }
    }

    // ── The walk ──────────────────────────────────────────────────────────────

    private static final class Checker {
        final ApiDefinition def;
        final Validation mode;
        final List<Violation> violations = new ArrayList<>();
        String parameter = "";
        @Nullable String parameterDescription;

        Checker(ApiDefinition def, Validation mode) {
            this.def = def;
            this.mode = mode;
        }

        boolean strict() { return mode == Validation.STRICT; }

        boolean full() { return violations.size() >= MAX_VIOLATIONS; }

        void add(String parameter, String path, String rule, String message) {
            if (!full()) violations.add(new Violation(parameter, path, rule, message));
        }

        void add(String path, String rule, String message) {
            add(parameter, path, rule, message);
        }

        /**
         * A value of the wrong type. From a text transport: {@code must be an integer, got "x"}; from JSON,
         * which has types: {@code must be a JSON integer, got the string "5"}.
         */
        void typeError(String path, String plain, String json, Object value, boolean text, boolean secret) {
            String got = secret ? (text ? "" : ", got " + jsonTypeOf(value))
                    : text && value instanceof String s ? ", got " + show(s) : ", got " + describe(value);
            add(path, "type", "must be " + (text ? plain : json) + got);
        }

        /**
         * The enum violation from {@code start} on at {@code path} of a JSON number or boolean checked as its text:
         * {@code got the boolean true}, {@code got the number 1}, as a type error names a JSON value, where {@code got
         * "true"} said a string was sent. Only the enum's: a value of the enum may be {@code "1"}, and the message must
         * say that {@code 1} is not it. Decided 2026-12-12 (round-33 feedback).
         */
        void shownWithType(int start, String path, String asText, Object value) {
            String was = "got " + show(asText), now = "got " + describe(value);
            for (int k = start; k < violations.size(); k++) {
                Violation v = violations.get(k);
                if (!v.path().equals(path) || !v.rule().equals("enum") || !v.message().contains(was)) continue;
                violations.set(k, new Violation(v.parameter(), v.path(), v.rule(), v.message().replace(was, now),
                        v.parameters()));
            }
        }

        /**
         * A JSON array of strings sent for a string whose pattern is described, such as a comma-separated list of ids
         * ({@code "ids": ["g", "j"]}): the last violation, its type error, adds the description and the string to send,
         * {@code (ids separated by commas, such as r,r.0: send "g,j")}, only where the items joined with commas pass
         * every check of the string (enum, length, pattern, format), so that the hint is right. Decided 2026-12-12
         * (round-33 feedback). JSON numbers too, written as JSON writes them, {@code "view": [0, 0, 100, 100]}: {@code
         * send "0,0,100,100"} (round-34 feedback).
         */
        void joinedAdvice(StringType st, String path, Object value, boolean text, boolean secret) {
            if (text || secret || st.patternDescription() == null || st.pattern() == null || violations.isEmpty()
                    || !(value instanceof Collection<?> items) || items.isEmpty()) return;
            List<String> parts = new ArrayList<>();
            for (Object item : items) {
                String part = item instanceof String string ? string : numberText(item);
                if (part == null || part.contains(",")) return;
                parts.add(part);
            }
            String joined = String.join(",", parts);
            if (Enums.canonical(st, joined) == null || st.notBlank() && joined.isBlank()) return;
            int length = joined.codePointCount(0, joined.length());
            if (st.minLength() != null && length < st.minLength() || st.maxLength() != null && length > st.maxLength())
                return;
            if (!(PATTERNS.computeIfAbsent(st.pattern(), ArgumentValidator::compile) instanceof Pattern p)
                    || !p.matcher(joined).find()) return;
            if (st.format() != null && format(st.format(), joined) != null) return;
            // whole, or the hint would not be what to send
            if (length > MAX_SHOWN) return;
            int k = violations.size() - 1;
            Violation v = violations.get(k);
            if (!v.rule().equals("type") || !v.path().equals(path)) return;
            violations.set(k, new Violation(v.parameter(), v.path(), v.rule(), v.message() + " ("
                    + stripPeriod(st.patternDescription().strip()) + ": send " + show(joined) + ")", v.parameters()));
        }

        /**
         * A JSON number as text: an integer as it is, {@code 100}; a decimal without trailing zeros and without an
         * exponent, {@code 0.5}; null for anything else, and for a number that is not finite.
         */
        private static @Nullable String numberText(@Nullable Object item) {
            if (item instanceof Integer || item instanceof Long || item instanceof Short || item instanceof Byte
                    || item instanceof java.math.BigInteger) return item.toString();
            java.math.BigDecimal decimal;
            if (item instanceof java.math.BigDecimal d) decimal = d;
            else if ((item instanceof Double || item instanceof Float) && Double.isFinite(((Number) item).doubleValue()))
                decimal = new java.math.BigDecimal(item.toString());
            else return null;
            return decimal.stripTrailingZeros().toPlainString();
        }

        /**
         * The JSON text of an array or object sent as a JSON string, where the array or object itself was wanted
         * ({@code "json": "{\"email\": \"x\"}"}): the last violation, its type error, adds {@code ; send the object
         * itself, not its JSON text} ({@code the array itself} for an array), only where the string is one JSON value
         * of that shape. Decided 2026-12-12 (round-25 feedback).
         */
        void jsonTextAdvice(String path, Object value, boolean text, boolean object) {
            if (text || !(value instanceof String s) || violations.isEmpty()) return;
            String advice = advice(s, object);
            if (advice == null) return;
            int k = violations.size() - 1;
            Violation v = violations.get(k);
            if (!v.rule().equals("type") || !v.path().equals(path)) return;
            violations.set(k, new Violation(v.parameter(), v.path(), v.rule(), v.message() + advice, v.parameters()));
        }

        /**
         * {@code value} against {@code declared}.
         *
         * @param text whether the value came as text from a text transport, so that a text form such as
         *             {@code "5"} counts; also in {@link Validation#LENIENT}
         */
        void value(ParameterType declared, @Nullable Object value, String path, boolean text, boolean secret) {
            if (full()) return;
            ParameterType type;
            try {
                type = def.resolve(declared);
            } catch (IllegalArgumentException unresolvable) {
                return;   // a broken model is not the caller's fault
            }
            if (value == null) {
                if (!(type instanceof AnyType)) add(path, "type", "must not be null");
                return;
            }
            boolean textOk = text || mode == Validation.LENIENT;
            switch (type) {
                case StringType st -> {
                    if (value instanceof String s) string(st, declared, s, path, secret);
                    // a JSON number or boolean where a string is declared stands for its text
                    else if (strict() && isTextual(value)) {
                        int start = violations.size();
                        string(st, declared, Arguments.textOf(value), path, secret);
                        if (!text) shownWithType(start, path, Arguments.textOf(value), value);
                    } else if (strict()) {
                        typeError(path, "a string", "a JSON string", value, text, secret);
                        joinedAdvice(st, path, value, text, secret);
                    }
                }
                case SecretType ignored -> {
                    if (!(value instanceof String) && !isTextual(value) && strict())
                        typeError(path, "a string", "a JSON string", value, text, true);
                }
                case IntegerType it -> {
                    BigDecimal n = integer(value, textOk);
                    if (n == null) {
                        // 99999999999999999999 or 1E400: too large, not "not an integer" (round-28 feedback)
                        int beyond = beyondLong(value, textOk);
                        if (beyond != 0) {
                            outOfRange(beyond, it.minValue(), it.maxValue(), it.minExclusive(), it.maxExclusive(),
                                    it.enumValues(), String.valueOf(Long.MIN_VALUE), String.valueOf(Long.MAX_VALUE), path);
                            return;
                        }
                        typeError(path, "an integer", "a JSON integer", value, text, secret);
                        return;
                    }
                    List<BigDecimal> allowed = it.enumValues().stream().map(BigDecimal::valueOf).toList();
                    bounds(n, it.minValue() == null ? null : BigDecimal.valueOf(it.minValue()),
                            it.maxValue() == null ? null : BigDecimal.valueOf(it.maxValue()),
                            it.minExclusive(), it.maxExclusive(), allowed, path, secret);
                }
                case NumberType nt -> {
                    BigDecimal n = number(value, textOk);
                    if (n == null) {
                        // 1E400, which a double holds as Infinity: too large (round-28 feedback)
                        int beyond = beyondDouble(value, textOk);
                        if (beyond != 0) {
                            outOfRange(beyond, nt.minValue(), nt.maxValue(), nt.minExclusive(), nt.maxExclusive(),
                                    nt.enumValues(), String.valueOf(-Double.MAX_VALUE), String.valueOf(Double.MAX_VALUE), path);
                            return;
                        }
                        typeError(path, "a number", "a JSON number", value, text, secret);
                        return;
                    }
                    List<BigDecimal> allowed = nt.enumValues().stream().map(BigDecimal::valueOf).toList();
                    bounds(n, nt.minValue() == null ? null : BigDecimal.valueOf(nt.minValue()),
                            nt.maxValue() == null ? null : BigDecimal.valueOf(nt.maxValue()),
                            nt.minExclusive(), nt.maxExclusive(), allowed, path, secret);
                }
                case BooleanType ignored -> {
                    if (bool(value, textOk) == null)
                        typeError(path, "true or false", "a JSON boolean (true or false)", value, text, secret);
                }
                case ArrayType at -> {
                    Parsed<Collection<?>> items = collection(value, text, textOk);
                    if (items == null) {
                        if (notJson(value, textOk, path, secret)) return;
                        typeError(path, "an array", "a JSON array", value, text, secret);
                        jsonTextAdvice(path, value, text, false);
                        return;
                    }
                    if (arrayText(items, at.items(), path, secret)) return;
                    size(items.value.size(), at.minItems(), at.maxItems(), path);
                    boolean single = withoutIndex(items, secret);
                    int start = violations.size();
                    int i = 0;
                    for (Object item : items.value) {
                        String at_ = single ? path : path + "[" + i++ + "]";
                        // ["[\"a.txt\"]"]: an item that is an array's JSON text (round-28 feedback)
                        if (!single && itemArrayText(items, at.items(), item, at_, path)) continue;
                        value(at.items(), item, at_, items.text, secret);
                    }
                    if (items.value instanceof SingleValueList) singleTypeError(at.items(), items.value, path, start, secret);
                    if (single) mergeEnumItems(at.items(), items.value, path, start, secret);
                }
                case ObjectType ot -> {
                    Parsed<Map<?, ?>> map = map(value, text, textOk);
                    if (map == null) {
                        if (notJson(value, textOk, path, secret)) return;
                        typeError(path, "an object", "a JSON object", value, text, secret);
                        jsonTextAdvice(path, value, text, true);
                        return;
                    }
                    object(ot, map.value, path, map.text, secret);
                }
                case BinaryType ignored -> { }   // only presence is checked
                // any value; JSON text for it holds one value, and no key twice (round-25 feedback)
                case AnyType ignored -> {
                    anyJson(value, text, path, secret);
                    // 1e400, which JSON reads as Infinity and an executor stores as "Infinity" (round-29 feedback)
                    finite(text && value instanceof String s ? parsedJson(s) : value, path);
                }
                case TypeRef ignored -> { }      // resolved above
            }
        }

        /**
         * Text for an object or array that starts as JSON does (a brace or {@code [}) and does not parse: {@code is not
         * JSON: Unexpected character ('e' (code 101)): was expecting double-quote to start field name (line 1, column
         * 3)}, the parser's reason, where "must be an object, got ..." hid what was wrong. Valid JSON
         * of the other shape is still {@code must be an object}. Decided 2026-12-12 (round-23 feedback).
         *
         * @return whether it was reported
         */
        boolean notJson(Object value, boolean textOk, String path, boolean secret) {
            if (!textOk || !(value instanceof String s)) return false;
            String t = s.strip();
            if (!t.startsWith("[") && !t.startsWith("{")) return false;
            // --filter '{"status": "open", "status": "done"}': filter.status: is given more than once, where the
            // parser kept the last (decided 2026-12-12, round-24 feedback)
            // --json '{"email": "x"},{"firstName": "Y"}': the parser read the first and dropped the rest (decided
            // 2026-12-12, round-25 feedback)
            JsonText.Position more = JsonText.trailing(s);
            if (more != null) {
                add(path, "type", "has more after its JSON value " + more.whereShort());
                return true;
            }
            List<List<Object>> duplicates = JsonDuplicates.find(t);
            if (!duplicates.isEmpty()) {
                for (List<Object> d : duplicates) add(JsonDuplicates.path(path, d), "duplicate", "is given more than once");
                return true;
            }
            try {
                JSON.readValue(t, Object.class);
                return false;
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                String reason = e.getOriginalMessage() == null ? "" : e.getOriginalMessage()
                        .replaceAll("\\s*\\(start marker at \\[Source:[^]]*]\\)", "")
                        .replaceAll("\\s+", " ").strip();
                var at = e.getLocation();
                String where = at == null || at.getLineNr() < 1 ? ""
                        : " (line " + at.getLineNr() + ", column " + at.getColumnNr() + ")";
                // a secret's reason may quote its characters: only where it breaks
                add(path, "type", "is not JSON" + (secret || reason.isEmpty() ? "" : ": " + reason) + where);
                return true;
            } catch (Exception other) {
                return false;
            }
        }

        /**
         * Text for an {@link AnyType} parameter that is JSON, as its first value shows (an object or an array): it is
         * refused where it goes on after that value, {@code has more after its JSON value (column 10)}, or gives a key
         * twice, {@code lenses: is given more than once}; it would be passed on as half of what was typed (adir's
         * {@code saveLenses -c '{"lenses":[],"lenses":[{"name":"x"}]}'} saved the last, exit 0). Text that is no JSON
         * stays text. Decided 2026-12-12 (round-25 feedback).
         */
        void anyJson(Object value, boolean text, String path, boolean secret) {
            if (!text || !(value instanceof String s)) return;
            String t = s.strip();
            if (!t.startsWith("[") && !t.startsWith("{")) return;
            JsonText.Position more = JsonText.trailing(s);
            if (more != null) {
                add(path, "type", "has more after its JSON value " + more.whereShort());
                return;
            }
            for (List<Object> d : JsonDuplicates.find(t)) add(JsonDuplicates.path(path, d), "duplicate", "is given more than once");
        }

        /** A {@link ListParam}: a list, its size as {@code minItems}/{@code maxItems}, each item. */
        void list(ListParam lp, Object value, String path, boolean text, boolean secret) {
            Parsed<Collection<?>> items = collection(value, text, text || mode == Validation.LENIENT);
            if (items == null) {
                typeError(path, "an array", "a JSON array", value, text, secret);
                jsonTextAdvice(path, value, text, false);
                return;
            }
            // an array's JSON text sent as the lone string: before the split hint (round-26 feedback)
            if (arrayText(items, lp.itemType(), path, secret)) return;
            // one JSON string with the separator, sent for a list that accepts a single value and splits text: the
            // CLI's -H java,dir hides both, {"hideTypes": "java,dir"} hid nothing. Refused, valid item or not, with
            // how to send several; an array is never split, ["java,dir"] is one item (decided 2026-12-12, round-23)
            if (items.value instanceof SingleValueList && !items.text && lp.split() != null && !lp.split().isEmpty()
                    && items.value.size() == 1 && items.value.iterator().next() instanceof String s
                    && s.contains(lp.split())) {
                // {"hideTypes": ","}: no item at all, so no array to send (was ["",""]); the array of the others is
                // built from the trimmed items, as the CLI reads them (decided 2026-12-12, round-24 feedback)
                // {"items": "[\"a.txt\"],[\"docs\"]"}: an array of JSON texts would be no hint that works; refused
                // without one (decided 2026-12-12, round-27 feedback)
                if (jsonParts(s, lp.split())) {
                    add(path, "type", "must be a JSON array, got " + (secret ? "a string" : describe(s)));
                    return;
                }
                String array = splitArray(s, lp.split());
                // {"status": "open,nope"}: an example only where it works, every part an item (round-28 feedback)
                if (array != null && !secret && !worksAsItems(lp, SplitItems.of(s, lp.split()))) {
                    add(path, "type", "is one string with " + quote(lp.split()) + " in it; to give several, send an "
                            + "array");
                    return;
                }
                add(path, "type", array == null ? SplitItems.noItemMessage(s, secret)
                        : "is one string with " + quote(lp.split()) + " in it; to give several, send an "
                        + "array" + (secret ? "" : ": " + array));
                return;
            }
            size(items.value.size(), lp.minSize(), lp.maxSize(), path);
            boolean single = withoutIndex(items, secret);
            int start = violations.size();
            int i = 0;
            boolean splits = items.text && lp.split() != null && !lp.split().isEmpty();
            // the items refused that may be meant as several, and where their first violation is
            Map<Integer, Integer> refused = new LinkedHashMap<>();
            for (Object item : items.value) {
                int index = i++;
                int before = violations.size();
                // --status=open,,done: the empty item is told where it is, --status[1] (round-25 feedback)
                boolean empty = splits && items.value.size() > 1 && "".equals(item);
                String itemPath = single && !empty ? path : path + "[" + index + "]";
                // {"items": ["[\"a.txt\"]"]}: an item that is an array's JSON text (round-28 feedback)
                if (!single && itemArrayText(items, lp.itemType(), item, itemPath, path)) continue;
                value(lp.itemType(), item, itemPath, items.text, secret);
                if (violations.size() > before && !items.text && !secret) refused.put(index, before);
                if (violations.size() > before && empty) emptyItem(before);
                if (violations.size() > before && splits && !secret) otherSeparator(lp, item, before);
            }
            if (!refused.isEmpty()) splitHint(lp, items.value, refused);
            if (items.value instanceof SingleValueList) singleTypeError(lp.itemType(), items.value, path, start, secret);
            if (single) mergeEnumItems(lp.itemType(), items.value, path, start, secret);
        }

        /**
         * A lone JSON string sent for a list or array that {@code acceptSingle()}, that is the JSON text of exactly one
         * array ({@code "items": "[\"a.txt\"]"}), is refused, {@code must be a JSON array, got the string "[…]"; send
         * the array itself, not its JSON text}, before it is wrapped as one item: adir's {@code historyForget
         * {"items": "[\"a.txt\"]"}} answered 200 and forgot nothing, the item being the text itself. Text that is no
         * single JSON array ({@code [WIP] title}, {@code a,b}) is one item as before; so is any string where the items
         * are themselves arrays or of any type. Decided 2026-12-12 (round-26 feedback).
         *
         * @return whether it was refused
         */
        boolean arrayText(Parsed<Collection<?>> items, ParameterType itemType, String path, boolean secret) {
            if (!(items.value instanceof SingleValueList) || items.text || items.value.size() != 1
                    || !(items.value.iterator().next() instanceof String s)) return false;
            String advice = advice(s, false);
            if (advice == null) return false;
            try {
                ParameterType t = def.resolve(itemType);
                if (t instanceof ArrayType || t instanceof AnyType) return false;
            } catch (IllegalArgumentException unresolvable) {
                return false;
            }
            add(path, "type", "must be a JSON array, got " + (secret ? "a string" : describe(s)) + advice);
            return true;
        }

        /**
         * A single value sent for a list that {@code acceptSingle()}, of the wrong type, is told both forms it may
         * take: {@code must be a JSON array of strings, or a string, got an object} (was {@code must be a JSON string,
         * got an object}, which hid that an array is the list's own form). Round-7 feedback.
         */
        void singleTypeError(ParameterType itemType, Collection<?> items, String path, int start, boolean secret) {
            String[] nouns;
            try {
                nouns = typeNouns(def.resolve(itemType));
            } catch (IllegalArgumentException unresolvable) {
                return;
            }
            if (nouns == null) return;
            for (int k = start; k < violations.size(); k++) {
                Violation v = violations.get(k);
                if (!v.path().equals(path) || !v.rule().equals("type")) continue;
                Object item = items.iterator().next();
                String got = item == null ? "null" : secret ? jsonTypeOf(item) : describe(item);
                // "patches": "[…]": the array's JSON text (round-25 feedback)
                String advice = item instanceof String str ? advice(str, false) : null;
                violations.set(k, new Violation(v.parameter(), path, "type",
                        "must be a JSON array of " + nouns[1] + ", or " + nouns[0] + ", got " + got
                                + (advice == null ? "" : advice), v.parameters()));
            }
        }

        /**
         * Items reported at the list itself (they came as text) that are none of an enum: one violation with all of
         * them, {@code must be one of A, B, C; got "Z", "Q"}, instead of the same message once per item.
         */
        void mergeEnumItems(ParameterType itemType, Collection<?> items, String path, int start, boolean secret) {
            ParameterType type;
            try {
                type = def.resolve(itemType);
            } catch (IllegalArgumentException unresolvable) {
                return;
            }
            if (!(type instanceof StringType st) || st.enumValues().isEmpty()) return;
            List<Integer> at = new ArrayList<>();
            for (int k = start; k < violations.size(); k++) {
                Violation v = violations.get(k);
                if (v.path().equals(path) && v.rule().equals("enum")) at.add(k);
            }
            if (at.size() < 2) return;
            List<String> bad = new ArrayList<>();
            for (Object item : items) {
                String s = item instanceof String str ? str : item != null && isTextual(item) ? Arguments.textOf(item) : null;
                if (s != null && Enums.canonical(st, s) == null && !bad.contains(s)) bad.add(s);
            }
            Violation first = violations.get(at.get(0));
            violations.set(at.get(0), new Violation(first.parameter(), path, "enum", Enums.violation(st, bad, secret)));
            for (int k = at.size() - 1; k >= 1; k--) violations.remove((int) at.get(k));
        }

        /**
         * Whether the items are reported without an index, at the parameter itself: where the caller wrote no
         * array. That is a single value sent for the list ({@code acceptSingle}), and items that came as text, from
         * a repeated or split CLI option or query parameter, where an index would count across repeats and splits
         * the caller never numbered; their messages show the value ({@code got "bogus"}), except a secret's, which
         * keeps its index. An array sent as JSON keeps its indexes.
         */
        boolean withoutIndex(Parsed<Collection<?>> items, boolean secret) {
            return items.value instanceof SingleValueList || items.text && !secret;
        }

        /**
         * The violations from {@code from} on, of an empty item of a split list ({@code --status=open,,done}), say
         * {@code got an empty item} for {@code got ""}. Decided 2026-12-12 (round-25 feedback).
         */
        void emptyItem(int from) {
            for (int k = from; k < violations.size(); k++) {
                Violation v = violations.get(k);
                String message = v.message().replace("got \"\"", "got an empty item");
                if (!message.equals(v.message()))
                    violations.set(k, new Violation(v.parameter(), v.path(), v.rule(), message, v.parameters()));
            }
        }

        /**
         * A text item of a list that splits at {@code ,}, refused, whose parts at white space or {@code ;} are each a
         * valid item ({@code --status "open done"}, {@code "open; done"}): its first violation adds {@code ; to give
         * several, separate them with ","}. Not where any part is invalid: the hint must work. Decided 2026-12-12
         * (round-25 feedback).
         */
        void otherSeparator(ListParam lp, Object item, int index) {
            if (!(item instanceof String s) || lp.split().isBlank() || lp.split().equals(";")) return;
            String[] parts = s.strip().split("\\s*;\\s*|\\s+");
            if (parts.length < 2) return;
            for (String part : parts) {
                if (part.isEmpty() || JsonText.isOneArrayOrObject(part)) return;
                Checker probe = new Checker(def, mode);
                probe.parameter = parameter;
                probe.value(lp.itemType(), part, "item", true, false);
                if (!probe.violations.isEmpty()) return;
            }
            Violation v = violations.get(index);
            violations.set(index, new Violation(v.parameter(), v.path(), v.rule(),
                    v.message() + "; to give several, separate them with " + quote(lp.split()), v.parameters()));
        }

        /**
         * JSON string items, refused, that contain the separator of a list that splits text ({@code "open,done"}),
         * were meant as several: the first one's first violation says how to send them, {@code ; to give several, send
         * an array: ["open","done","unknown"]}, the whole array with each such item spread, so that following it drops
         * no other item. Only where it works: every item of that array valid, and as many as the list takes; else no
         * hint. Decided 2026-12-12 (round-28 feedback): bcard's {@code {"status": ["open,nope"]}} was told {@code
         * ["open","nope"]}, which fails, and {@code ["open,done","unknown"]} {@code ["open","done"]}, which drops
         * {@code "unknown"}.
         *
         * @param refused the index of each refused item, to that of its first violation
         */
        void splitHint(ListParam lp, Collection<?> items, Map<Integer, Integer> refused) {
            String separator = lp.split();
            if (separator == null || separator.isEmpty()) return;
            List<Object> spread = new ArrayList<>();
            Integer first = null;
            int index = 0;
            for (Object item : items) {
                if (refused.containsKey(index) && item instanceof String s && s.contains(separator)) {
                    // a part that is the JSON text of an array or object: no array of JSON texts (round-27 feedback)
                    if (jsonParts(s, separator)) return;
                    List<String> parts = SplitItems.of(s, separator);
                    if (parts.isEmpty()) return;
                    spread.addAll(parts);
                    if (first == null) first = refused.get(index);
                } else {
                    spread.add(item);
                }
                index++;
            }
            if (first == null || !worksAsItems(lp, spread)) return;
            String array;
            try {
                array = JSON.writeValueAsString(spread);
            } catch (Exception unwritable) {
                return;
            }
            Violation v = violations.get(first);
            violations.set(first, new Violation(v.parameter(), v.path(), v.rule(),
                    v.message() + "; to give several, send an array: " + array, v.parameters()));
        }

        /** Whether {@code items}, sent as a JSON array, would pass: as many as the list takes, each valid. */
        boolean worksAsItems(ListParam lp, List<?> items) {
            if (items.size() < lp.minSize() || lp.maxSize() != null && items.size() > lp.maxSize()) return false;
            for (Object item : items) {
                Checker probe = new Checker(def, mode);
                probe.parameter = parameter;
                probe.value(lp.itemType(), item, "item", false, false);
                if (!probe.violations.isEmpty()) return false;
            }
            return true;
        }

        /**
         * An item of a JSON array, of a list or array of scalar items, that is the JSON text of exactly one array, as
         * {@link JsonText#STRICT} reads it, is refused: {@code items[0]: is the JSON text of an array; send its items as
         * items of items}, rule {@code type}. adir's REST and MCP {@code historyForget {"items": ["[\"a.txt\"]"]}}
         * answered 200 and forgot nothing. Text that is near JSON ({@code "['a.txt']"}, {@code "[a.txt]"},
         * {@code "[\"a.txt\",]"}) is an item as before, as such text can be a value. Decided 2026-12-12 (round-28
         * feedback).
         *
         * @return whether it was refused
         */
        boolean itemArrayText(Parsed<Collection<?>> items, ParameterType itemType, Object item, String itemPath,
                              String listPath) {
            if (items.text || items.value instanceof SingleValueList || !(item instanceof String s)
                    || !JsonText.isOneArray(s)) return false;
            try {
                ParameterType t = def.resolve(itemType);
                if (!(t instanceof StringType || t instanceof SecretType || t instanceof IntegerType
                        || t instanceof NumberType || t instanceof BooleanType)) return false;
            } catch (IllegalArgumentException unresolvable) {
                return false;
            }
            add(itemPath, "type", "is the JSON text of an array; send its items as items of " + listPath);
            return true;
        }

        void object(ObjectType ot, Map<?, ?> map, String path, boolean text, boolean secret) {
            for (String name : ot.required())
                if (!map.containsKey(name)) add(child(path, name), "required", "is required");
            boolean closed = Boolean.FALSE.equals(ot.additionalProperties())
                    || (ot.additionalProperties() == null && !ot.properties().isEmpty());
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String name = String.valueOf(e.getKey());
                ParameterType type = ot.properties().get(name);
                if (type != null) {
                    value(type, e.getValue(), child(path, name), text, secret);
                } else if (strict() && closed) {
                    add(child(path, name), "additionalProperties", ot.properties().isEmpty()
                            ? "is not allowed; the object takes no properties"
                            : "is not allowed; the properties are " + String.join(", ", ot.properties().keySet()));
                } else {
                    // a property no type speaks for: any value, but not 1e400 read as Infinity (round-29 feedback)
                    finite(e.getValue(), child(path, name));
                }
            }
        }

        void string(StringType st, ParameterType declared, String s, String path, boolean secret) {
            if (Enums.canonical(st, s) == null) add(path, "enum", Enums.violation(st, s, secret));
            boolean blank = st.notBlank() && s.isBlank();
            if (blank) add(path, "notBlank", "must not be blank" + got(s, secret, ", "));
            int length = s.codePointCount(0, s.length());
            if (st.minLength() != null && length < st.minLength())
                add(path, "minLength", "must be at least " + st.minLength() + " characters long" + got(s, secret, ", "));
            if (st.maxLength() != null && length > st.maxLength())
                add(path, "maxLength", "must be at most " + st.maxLength() + " characters long" + got(s, secret, ", "));
            // a blank value is told only that: keysBind -w "  " was also told the pattern (round-26 feedback)
            if (st.pattern() != null && !blank) {
                Object compiled = PATTERNS.computeIfAbsent(st.pattern(), ArgumentValidator::compile);
                if (compiled instanceof Pattern p) {
                    if (!p.matcher(s).find()) add(path, "pattern", patternMessage(st, declared, path) + got(s, secret, ", "));
                } else if (strict()) {
                    add(path, "pattern", "cannot be checked against the pattern " + st.pattern()
                            + ", which Java's regular expressions do not support");
                }
            }
            if (strict() && st.format() != null) {
                String expected = format(st.format(), s);
                if (expected != null) add(path, "format", "must be " + expected + got(s, secret, ", "));
            }
        }

        /**
         * What a value that does not match the pattern must be: the pattern's description, else that of the
         * type or (for the argument itself) the parameter, else the regular expression.
         */
        String patternMessage(StringType st, ParameterType declared, String path) {
            if (st.patternDescription() != null) return "must be " + st.patternDescription();
            String described = def.descriptionOf(declared);
            if (described == null && path.equals(parameter)) described = parameterDescription;
            if (described != null && !described.isBlank())
                return "is not in the expected form (" + stripPeriod(described.strip()) + ")";
            return "does not match the pattern " + st.pattern();
        }

        void bounds(BigDecimal n, @Nullable BigDecimal min, @Nullable BigDecimal max, boolean minExclusive,
                    boolean maxExclusive, List<BigDecimal> allowed, String path, boolean secret) {
            if (!allowed.isEmpty() && allowed.stream().noneMatch(a -> a.compareTo(n) == 0))
                add(path, "enum", "must be one of " + allowed.stream().map(ArgumentValidator::show)
                        .collect(Collectors.joining(", ")) + got(n, secret, "; "));
            if (min != null && minExclusive && n.compareTo(min) <= 0)
                add(path, "exclusiveMinimum", "must be more than " + show(min) + got(n, secret, ", "));
            else if (min != null && !minExclusive && n.compareTo(min) < 0)
                add(path, "minimum", "must be at least " + show(min) + got(n, secret, ", "));
            if (max != null && maxExclusive && n.compareTo(max) >= 0)
                add(path, "exclusiveMaximum", "must be less than " + show(max) + got(n, secret, ", "));
            else if (max != null && !maxExclusive && n.compareTo(max) > 0)
                add(path, "maximum", "must be at most " + show(max) + got(n, secret, ", "));
        }

        /**
         * A number beyond what the type holds ({@code beyond} its sign): {@code is too large; at most
         * 9223372036854775807}, or the declared bound where there is one, {@code must be one of …} for an enum. The
         * value is not shown: {@code 1E400} would show as {@code Infinity}. Decided 2026-12-12 (round-28 feedback).
         */
        void outOfRange(int beyond, @Nullable Number min, @Nullable Number max, boolean minExclusive,
                        boolean maxExclusive, List<? extends Number> allowed, String lowest, String highest,
                        String path) {
            if (!allowed.isEmpty()) {
                add(path, "enum", "must be one of " + allowed.stream().map(ArgumentValidator::show)
                        .collect(Collectors.joining(", ")));
                return;
            }
            if (beyond > 0) {
                boolean declared = max != null;
                add(path, declared && maxExclusive ? "exclusiveMaximum" : "maximum", "is too large; "
                        + (declared && maxExclusive ? "less than " : "at most ") + (declared ? show(max) : highest));
            } else {
                boolean declared = min != null;
                add(path, declared && minExclusive ? "exclusiveMinimum" : "minimum", "is too small; "
                        + (declared && minExclusive ? "more than " : "at least ") + (declared ? show(min) : lowest));
            }
        }

        /**
         * A number JSON reads as an infinite double ({@code 1e400}), anywhere in a value that no number type speaks for
         * (an {@code anyType()} value, a property an object does not declare, an item of either): {@code json.data.n: is
         * too large; at most 1.7976931348623157E308} (rule {@code maximum}; {@code is too small; at least
         * -1.7976931348623157E308}, rule {@code minimum}). It reached the executor as {@code Infinity}, which kbt stored
         * as the string {@code "Infinity"}. Refused, as round 28 refuses it for a {@code numberType()}, rather than kept
         * as a {@code BigDecimal}, which no other value of a JSON transport is. A whole number of any size is a {@code
         * BigInteger} and stays. Decided 2026-12-12 (round-29 feedback).
         */
        void finite(@Nullable Object value, String path) {
            if (full()) return;
            switch (value) {
                case null -> { }
                case Double d when d.isNaN() -> add(path, "type", "must be a finite number");
                case Double d when d.isInfinite() -> tooLargeForDouble(d > 0, path);
                case Float f when f.isNaN() -> add(path, "type", "must be a finite number");
                case Float f when f.isInfinite() -> tooLargeForDouble(f > 0, path);
                case Map<?, ?> m -> m.forEach((k, v) -> finite(v, child(path, String.valueOf(k))));
                case Collection<?> c -> {
                    int i = 0;
                    for (Object item : c) finite(item, path + "[" + i++ + "]");
                }
                default -> { }
            }
        }

        void tooLargeForDouble(boolean positive, String path) {
            outOfRange(positive ? 1 : -1, null, null, false, false, List.of(), String.valueOf(-Double.MAX_VALUE),
                    String.valueOf(Double.MAX_VALUE), path);
        }

        void size(int size, int min, @Nullable Integer max, String path) {
            if (size < min) add(path, "minItems", "must have at least " + items(min) + ", got " + size);
            if (max != null && size > max) add(path, "maxItems", "must have at most " + items(max) + ", got " + size);
        }
    }

    /**
     * {@code "open, done"} split at {@code ","} as a JSON array of its trimmed items, as {@link SplitItems} reads text:
     * {@code ["open","done"]}; null where it has no item ({@code ","}), which no array would be.
     */
    private static @Nullable String splitArray(String s, String separator) {
        List<String> items = SplitItems.of(s, separator);
        if (items.isEmpty()) return null;
        return items.stream().map(ArgumentValidator::quote).collect(Collectors.joining(",", "[", "]"));
    }

    /**
     * Whether a part of {@code s} split at {@code separator} is the JSON text of one array or object: the round-23
     * split hint would propose an array of JSON texts ({@code ["[\"a.txt\"]","[\"docs\"]"]}), which, followed, is
     * not what was meant. Decided 2026-12-12 (round-27 feedback).
     */
    private static boolean jsonParts(String s, String separator) {
        for (String part : SplitItems.of(s, separator)) if (JsonText.isOneArrayOrObject(part)) return true;
        // ["a.txt","docs"] split at "," is ["a.txt" and "docs"]: halves of one array's text
        if (JsonText.isOneArrayOrObject(s)) return true;
        // ["a","b"],["c","d"]: JSON values separated by commas, none of whose parts parses alone
        if (!s.strip().startsWith("[") && !s.strip().startsWith("{")) return false;
        try {
            Object values = JsonText.STRICT.readValue("[" + s + "]", Object.class);
            return values instanceof List<?> l && l.stream().anyMatch(v -> v instanceof List || v instanceof Map);
        } catch (Exception notJson) {
            return false;
        }
    }

    /** {@code {"a string", "strings"}}: one and several values of a JSON type, for messages; null for another type. */
    private static String @Nullable [] typeNouns(ParameterType type) {
        return switch (type) {
            case StringType ignored -> new String[]{"a string", "strings"};
            case SecretType ignored -> new String[]{"a string", "strings"};
            case IntegerType ignored -> new String[]{"an integer", "integers"};
            case NumberType ignored -> new String[]{"a number", "numbers"};
            case BooleanType ignored -> new String[]{"a boolean", "booleans"};
            case ObjectType ignored -> new String[]{"an object", "objects"};
            case ArrayType ignored -> new String[]{"an array", "arrays"};
            default -> null;
        };
    }

    private static String stripPeriod(String s) {
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    /** A JSON number or boolean, which stands for its text where a string is declared. */
    private static boolean isTextual(Object value) {
        return value instanceof Boolean || value instanceof Number n && !(n instanceof Double d && !Double.isFinite(d))
                && !(n instanceof Float f && !Float.isFinite(f));
    }

    private static String items(int n) {
        return n == 1 ? "1 item" : n + " items";
    }

    /** A value and whether its parts may still be text forms. */
    private record Parsed<T>(T value, boolean text) {}

    // ── Values as they arrive ─────────────────────────────────────────────────

    private static @Nullable BigDecimal integer(Object value, boolean textOk) {
        BigDecimal n = switch (value) {
            case Integer i -> BigDecimal.valueOf(i);
            case Long l -> BigDecimal.valueOf(l);
            case Short s -> BigDecimal.valueOf(s);
            case Byte b -> BigDecimal.valueOf(b);
            case BigInteger bi -> new BigDecimal(bi);
            case BigDecimal bd -> bd;
            case Double d -> Double.isFinite(d) ? BigDecimal.valueOf(d) : null;
            case Float f -> Float.isFinite(f) ? BigDecimal.valueOf(f) : null;
            case String s when textOk -> {
                try {
                    yield BigDecimal.valueOf(Long.parseLong(s.trim()));
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
            default -> null;
        };
        if (n == null) return null;
        // JSON Schema counts 1.0 as an integer; the model's integers are 64 bits
        if (n.signum() != 0 && n.stripTrailingZeros().scale() > 0) return null;
        if (n.compareTo(BigDecimal.valueOf(Long.MIN_VALUE)) < 0 || n.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0)
            return null;
        return n;
    }

    /**
     * The sign of a whole number beyond a {@code long} ({@code 99999999999999999999}, as JSON or as text), or of an
     * infinite double ({@code 1E400} as JSON reads it); 0 for any other value.
     */
    private static int beyondLong(Object value, boolean textOk) {
        BigDecimal n = switch (value) {
            case BigInteger bi -> new BigDecimal(bi);
            case BigDecimal bd -> bd;
            case Double d -> Double.isInfinite(d) ? null : BigDecimal.valueOf(d);
            case Float f -> Float.isInfinite(f) ? null : BigDecimal.valueOf(f);
            case String s when textOk && s.strip().matches("[+-]?[0-9]+") -> new BigDecimal(s.strip());
            default -> null;
        };
        if (n == null) {
            double d = value instanceof Double x ? x : value instanceof Float x ? x : 0;
            return Double.isInfinite(d) ? (d > 0 ? 1 : -1) : 0;
        }
        if (n.signum() != 0 && n.stripTrailingZeros().scale() > 0) return 0;
        if (n.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) return 1;
        if (n.compareTo(BigDecimal.valueOf(Long.MIN_VALUE)) < 0) return -1;
        return 0;
    }

    /** The sign of a number a double holds as an infinity: {@code 1E400} as JSON, or as text; 0 for any other value. */
    private static int beyondDouble(Object value, boolean textOk) {
        double d = switch (value) {
            case Double x -> x;
            case Float x -> x;
            case String s when textOk -> {
                try {
                    yield Double.parseDouble(s.strip());
                } catch (NumberFormatException e) {
                    yield 0;
                }
            }
            default -> 0;
        };
        if (value instanceof String s && (s.strip().equalsIgnoreCase("infinity") || s.strip().matches("[+-][Ii]nfinity")
                || s.strip().equalsIgnoreCase("nan"))) return 0;
        return Double.isInfinite(d) ? (d > 0 ? 1 : -1) : 0;
    }

    private static @Nullable BigDecimal number(Object value, boolean textOk) {
        return switch (value) {
            case Double d -> Double.isFinite(d) ? BigDecimal.valueOf(d) : null;
            case Float f -> Float.isFinite(f) ? new BigDecimal(f.toString()) : null;
            case BigDecimal bd -> bd;
            case BigInteger bi -> new BigDecimal(bi);
            case Number n -> BigDecimal.valueOf(n.longValue());
            case String s when textOk -> {
                try {
                    double d = Double.parseDouble(s.trim());
                    yield Double.isFinite(d) ? BigDecimal.valueOf(d) : null;
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
            default -> null;
        };
    }

    /** {@code true} or {@code false} as {@code ArgumentParser.parseBoolean} reads them; empty text is a flag given. */
    private static @Nullable Boolean bool(Object value, boolean textOk) {
        if (value instanceof Boolean b) return b;
        if (value instanceof String s && textOk) {
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "true", "" -> true;
                case "false" -> false;
                default -> null;
            };
        }
        return null;
    }

    private static @Nullable Parsed<Collection<?>> collection(Object value, boolean text, boolean textOk) {
        if (value instanceof Collection<?> c) return new Parsed<>(c, text);
        if (value instanceof Object[] array) return new Parsed<>(List.of(array), text);
        if (value instanceof String s && textOk && parseJson(s) instanceof List<?> list) return new Parsed<>(list, false);
        return null;
    }

    private static @Nullable Parsed<Map<?, ?>> map(Object value, boolean text, boolean textOk) {
        if (value instanceof Map<?, ?> m) return new Parsed<>(m, text);
        if (value instanceof String s && textOk && parseJson(s) instanceof Map<?, ?> m) return new Parsed<>(m, false);
        return null;
    }

    /**
     * {@code ; send the object itself, not its JSON text} where {@code s} is the JSON text of one object ({@code
     * object}) or of one array ({@code the array itself}); else null.
     */
    static @Nullable String advice(String s, boolean object) {
        Object parsed = parseJson(s);
        if (object ? !(parsed instanceof Map) : !(parsed instanceof List)) return null;
        return "; send the " + (object ? "object" : "array") + " itself, not its JSON text";
    }

    private static @Nullable Object parseJson(String text) {
        String t = text.strip();
        if (!t.startsWith("[") && !t.startsWith("{")) return null;
        try {
            // a key given twice is no value to pass on: notJson says which (round-24 feedback)
            // and one value: {…},{…} is not the first of them (round-25 feedback)
            return JsonText.STRICT.readValue(t, Object.class);
        } catch (Exception notJson) {
            return null;
        }
    }

    private static Object compile(String pattern) {
        try {
            return Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            return e;
        }
    }

    // ── Formats ───────────────────────────────────────────────────────────────

    /** What a value of this format must be, when {@code s} is not one; null when it is, or the format is not checked. */
    static @Nullable String format(String format, String s) {
        return switch (format) {
            case "date" -> parses(() -> LocalDate.parse(s)) ? null : "a date (RFC 3339 full-date, 2026-12-31)";
            case "date-time" -> parses(() -> OffsetDateTime.parse(s)) ? null
                    : "a date and time with offset (RFC 3339, 2026-12-31T23:59:00Z)";
            case "time" -> parses(() -> OffsetTime.parse(s)) ? null : "a time with offset (RFC 3339, 23:59:00Z)";
            case "email" -> email(s) ? null : "an email address";
            case "uri" -> uri(s, true) ? null : "an absolute URI";
            case "uri-reference" -> uri(s, false) ? null : "a URI reference";
            case "uuid" -> UUID.matcher(s).matches() ? null : "a UUID";
            case "ipv4" -> IPV4.matcher(s).matches() ? null : "an IPv4 address";
            case "ipv6" -> ipv6(s) ? null : "an IPv6 address";
            case "hostname" -> hostname(s) ? null : "a host name";
            case "int32" -> fits(s, Integer.MIN_VALUE, Integer.MAX_VALUE) ? null : "a 32-bit integer";
            case "int64" -> fits(s, Long.MIN_VALUE, Long.MAX_VALUE) ? null : "a 64-bit integer";
            case "byte" -> parses(() -> Base64.getDecoder().decode(s)) ? null : "base64";
            default -> null;
        };
    }

    private static boolean parses(Runnable parse) {
        try {
            parse.run();
            return true;
        } catch (DateTimeParseException | IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean email(String s) {
        int at = s.indexOf('@');
        if (at <= 0 || at != s.lastIndexOf('@')) return false;
        String domain = s.substring(at + 1);
        int dot = domain.indexOf('.');
        return dot > 0 && dot < domain.length() - 1 && s.chars().noneMatch(Character::isWhitespace);
    }

    private static boolean uri(String s, boolean absolute) {
        try {
            URI u = new URI(s);
            return !absolute || u.isAbsolute();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /** A literal address, never a DNS lookup: only hex digits, colons and dots get to {@link InetAddress}. */
    private static boolean ipv6(String s) {
        if (!s.contains(":") || !IPV6_CHARS.matcher(s).matches()) return false;
        try {
            InetAddress.getByName(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean hostname(String s) {
        String h = s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
        if (h.isEmpty() || h.length() > 253) return false;
        for (String label : h.split("\\.", -1)) if (!HOST_LABEL.matcher(label).matches()) return false;
        return true;
    }

    private static boolean fits(String s, long min, long max) {
        try {
            long l = Long.parseLong(s.trim());
            return l >= min && l <= max;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // ── Messages ──────────────────────────────────────────────────────────────

    /** {@code sep + "got " + value}, cut to {@value #MAX_SHOWN} characters; nothing for a secret. */
    private static String got(Object value, boolean secret, String sep) {
        return secret ? "" : sep + "got " + show(value);
    }

    /**
     * A value as messages show it: text as a JSON string, escaped and cut to 40 characters; numbers plain;
     * {@code an object}, {@code an array}.
     */
    public static String show(Object value) {
        return switch (value) {
            case String s -> quote(s);
            case BigDecimal bd -> bd.signum() == 0 ? "0" : bd.stripTrailingZeros().toPlainString();
            case Double d when Double.isFinite(d) -> show(BigDecimal.valueOf(d));
            case Number n -> n.toString();
            case Boolean b -> b.toString();
            case Map<?, ?> ignored -> "an object";
            case Collection<?> ignored -> "an array";
            case Object[] ignored -> "an array";
            default -> "a " + value.getClass().getSimpleName();
        };
    }

    /**
     * A JSON value with its type, as a type error names it: {@code the string "5"}, {@code the number 5},
     * {@code the boolean true}, {@code an object}, {@code an array}.
     */
    public static String describe(@Nullable Object value) {
        return switch (value) {
            case null -> "null";
            case String s -> "the string " + quote(s);
            case Number n -> "the number " + show(n);
            case Boolean b -> "the boolean " + b;
            default -> show(value);
        };
    }

    /** The JSON type of a value, without the value: for secrets. */
    private static String jsonTypeOf(Object value) {
        return switch (value) {
            case String ignored -> "a string";
            case Number ignored -> "a number";
            case Boolean ignored -> "a boolean";
            case Map<?, ?> ignored -> "an object";
            case Collection<?> ignored -> "an array";
            default -> "a " + value.getClass().getSimpleName();
        };
    }

    /** How long a word {@link #showWord} shows whole, in code points. */
    private static final int MAX_WORD = 60;

    /**
     * A word of a command line as a message quotes it, as a JSON string literal: whole up to {@value #MAX_WORD} code
     * points, else its start and its end around {@code …}, so that a long path is still recognised by its file name:
     * {@code "/home/me/projects/very/…/deep/inside/the/tree/README.adoc"}. Decided 2026-12-11 (round-9 feedback);
     * before, its first 40 code points only.
     */
    public static String showWord(String word) {
        // half of a surrogate pair as its escape, never "?" (decided 2026-12-12, round-31 feedback)
        return WholeCharacters.escaped(showWordRaw(word));
    }

    private static String showWordRaw(String word) {
        int n = word.codePointCount(0, word.length());
        if (n <= MAX_WORD) {
            try {
                return JSON.writeValueAsString(word);
            } catch (Exception e) {
                return "\"" + word + "\"";
            }
        }
        int head = 20, tail = MAX_WORD - head - 1;
        String start = word.substring(0, word.offsetByCodePoints(0, head));
        String end = word.substring(word.offsetByCodePoints(0, n - tail));
        try {
            String a = JSON.writeValueAsString(start), b = JSON.writeValueAsString(end);
            return a.substring(0, a.length() - 1) + "…" + b.substring(1);
        } catch (Exception e) {
            return "\"" + start + "…" + end + "\"";
        }
    }

    /** Text as a JSON string literal, cut to {@value #MAX_SHOWN} code points with {@code …}. */
    static String quote(String s) {
        boolean cut = s.codePointCount(0, s.length()) > MAX_SHOWN;
        String shown = cut ? s.substring(0, s.offsetByCodePoints(0, MAX_SHOWN)) : s;
        String quoted;
        try {
            quoted = JSON.writeValueAsString(shown);
        } catch (Exception e) {
            quoted = "\"" + shown + "\"";
        }
        // half of a surrogate pair as its escape, never "?" (decided 2026-12-12, round-31 feedback)
        quoted = WholeCharacters.escaped(quoted);
        return cut ? quoted.substring(0, quoted.length() - 1) + "…\"" : quoted;
    }

    /** The JSON value {@code text} is, as {@link JsonText#STRICT} reads it; null where it is none. */
    private static @Nullable Object parsedJson(String text) {
        try {
            return JsonText.STRICT.readValue(text.strip(), Object.class);
        } catch (Exception notJson) {
            return null;
        }
    }

    /**
     * {@code parent.name}, or {@code parent["odd name"]} for a name that is not a plain word; half of a surrogate
     * pair in it as its escape, {@code json["a\\ud83d"]}, never {@code ?} (round-31 feedback).
     */
    static String child(String parent, String name) {
        return NAME.matcher(name).matches() ? parent + "." + name
                : parent + "[\"" + WholeCharacters.escaped(name.replace("\\", "\\\\").replace("\"", "\\\"")) + "\"]";
    }
}
