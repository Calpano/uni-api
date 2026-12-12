package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.AnyType;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SingleParam;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns the text forms of arguments ({@code "5"} for an integer, {@code "true"}, JSON text for an object
 * or array, JSON text or plain text for {@link AnyType}), as the CLI hands them to executors
 * ({@link TextArguments}), into the JSON values they stand for. A client that sends
 * arguments on in a JSON body, as {@link com.calpano.uniapi.executor.RemoteRestExecutor} does, uses this,
 * since a server in {@link Validation#STRICT} takes no text forms in JSON. Text that is not a value of its
 * type is left as it is, for the server to reject.
 */
public final class TextForms {

    /**
     * One JSON value with no key twice: text that goes on after its value, or gives a key twice, is no value to send
     * (it is left as it is, for the server to refuse), never the first half of what was typed. Decided 2026-12-12
     * (round-25 feedback).
     */
    private static final ObjectMapper JSON = JsonText.STRICT;

    private TextForms() {}

    /** Every argument of {@code args} as JSON, by its parameter's type; unknown keys as they are. */
    public static Map<String, Object> toJson(ApiDefinition def, Operation op, Map<String, ?> args) {
        Map<String, Object> out = new LinkedHashMap<>(args);
        for (Parameter p : def.paramsOf(op)) {
            String key = ArgumentValidator.keyOf(p);
            if (!args.containsKey(key)) continue;
            out.put(key, toJson(def, p, args.get(key)));
        }
        return out;
    }

    /** The argument {@code v} of parameter {@code p} as JSON, by the parameter's type. */
    public static @Nullable Object toJson(ApiDefinition def, Parameter p, @Nullable Object v) {
        return switch (p) {
            case Flag ignored -> toJson(def, com.calpano.uniapi.model.ParamBuilder.booleanType(), v);
            case SingleParam sp -> toJson(def, sp.type(), v);
            case PositionalParam pp -> toJson(def, pp.type(), v);
            case ListParam lp -> v instanceof Collection<?> c ? items(def, lp.itemType(), c) : v;
        };
    }

    /** One value as JSON, by its type. */
    public static @Nullable Object toJson(ApiDefinition def, ParameterType declared, @Nullable Object value) {
        if (value == null) return null;
        ParameterType type;
        try {
            type = def.resolve(declared);
        } catch (IllegalArgumentException unresolvable) {
            return value;
        }
        return switch (type) {
            case IntegerType ignored when value instanceof String s -> {
                try {
                    long l = Long.parseLong(s.trim());
                    yield l == (int) l ? (Object) (int) l : (Object) l;
                } catch (NumberFormatException e) {
                    yield value;
                }
            }
            case NumberType ignored when value instanceof String s -> {
                try {
                    double d = Double.parseDouble(s.trim());
                    // 1e400: sent as the number typed, which the server refuses as too large, never as "Infinity"
                    // (round-29 feedback)
                    yield Double.isFinite(d) ? (Object) d : (Object) new java.math.BigDecimal(s.trim());
                } catch (NumberFormatException e) {
                    yield value;
                }
            }
            case BooleanType ignored when value instanceof String s -> switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "true" -> true;
                case "false" -> false;
                default -> value;
            };
            case ArrayType at -> {
                Object v = value instanceof String s ? parse(s) : value;
                yield v instanceof Collection<?> c ? items(def, at.items(), c) : value;
            }
            case ObjectType ot -> {
                Object v = value instanceof String s ? parse(s) : value;
                if (!(v instanceof Map<?, ?> m)) yield value;
                Map<String, Object> out = new LinkedHashMap<>();
                m.forEach((k, item) -> {
                    ParameterType t = ot.properties().get(String.valueOf(k));
                    out.put(String.valueOf(k), t == null ? item : toJson(def, t, item));
                });
                yield out;
            }
            // any JSON value: the JSON the text is, else the text itself
            case AnyType ignored when value instanceof String s -> {
                Object parsed = parseAny(s);
                yield parsed != NOT_JSON ? parsed : value;
            }
            default -> value;
        };
    }

    private static final Object NOT_JSON = new Object();

    private static @Nullable Object parseAny(String text) {
        try {
            return read(text);
        } catch (Exception notJson) {
            return NOT_JSON;
        }
    }

    /**
     * {@link JsonText#STRICT} with numbers beyond a double ({@code 1e400}) kept as {@code BigDecimal}, so that they are
     * sent as typed, for the server to refuse as too large, and never as {@code "Infinity"}, Jackson's text for the
     * infinite double. Other numbers are read as before. Decided 2026-12-12 (round-29 feedback).
     */
    private static final ObjectMapper EXACT = JsonText.STRICT.copy()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private static @Nullable Object read(String text) throws Exception {
        Object value = JSON.readValue(text, Object.class);
        return infinite(value) ? EXACT.readValue(text, Object.class) : value;
    }

    private static boolean infinite(@Nullable Object value) {
        return switch (value) {
            case Double d -> !Double.isFinite(d);
            case Map<?, ?> m -> m.values().stream().anyMatch(TextForms::infinite);
            case Collection<?> c -> c.stream().anyMatch(TextForms::infinite);
            case null, default -> false;
        };
    }

    private static List<Object> items(ApiDefinition def, ParameterType itemType, Collection<?> c) {
        List<Object> out = new ArrayList<>(c.size());
        for (Object item : c) out.add(toJson(def, itemType, item));
        return out;
    }

    private static @Nullable Object parse(String text) {
        try {
            return read(text);
        } catch (Exception notJson) {
            return null;
        }
    }
}
