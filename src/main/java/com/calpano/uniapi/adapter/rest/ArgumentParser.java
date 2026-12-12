package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.StringType;

import com.calpano.uniapi.validation.ArgumentValidator;
import com.calpano.uniapi.validation.Enums;
import com.calpano.uniapi.validation.Violation;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * Turns a path, query, header or cookie value, which HTTP delivers as text, into the value of its
 * declared type, as a JSON body would have it: {@code Integer} or {@code Long}, {@code Double},
 * {@code Boolean}, or the text. A value that is not of its type is a {@link BadArgument}, which the
 * server answers with 400 {@code BAD_ARGUMENT}, in the form argument validation uses.
 */
public final class ArgumentParser {

    private ArgumentParser() {}

    /** A value that does not convert: the violation, as {@code ArgumentValidator} would report it. */
    public static final class BadArgument extends IllegalArgumentException {
        private final Violation violation;

        BadArgument(Violation violation, @Nullable Throwable cause) {
            super(violation.toString(), cause);
            this.violation = violation;
        }

        public Violation violation() {
            return violation;
        }
    }

    public static Object parse(String name, String raw, ParameterType declared, ApiDefinition def) {
        ParameterType type = def.resolve(declared);
        if (type instanceof ArrayType at) type = def.resolve(at.items());   // one item of a repeated parameter
        try {
            return switch (type) {
                case IntegerType ignored -> {
                    long l = Long.parseLong(raw.trim());
                    yield l == (int) l ? (Object) (int) l : (Object) l;
                }
                case NumberType ignored -> Double.parseDouble(raw.trim());
                case BooleanType ignored -> parseBoolean(raw);
                case StringType st when !st.enumValues().isEmpty() -> {
                    String canonical = Enums.canonical(st, raw);
                    if (canonical == null)
                        throw new BadArgument(new Violation(name, name, "enum", Enums.violation(st, raw, false)), null);
                    yield canonical;
                }
                default -> raw;
            };
        } catch (NumberFormatException e) {
            throw new BadArgument(new Violation(name, name, "type", "must be "
                    + (type instanceof IntegerType ? "an integer" : "a number") + ", got " + ArgumentValidator.show(raw)), e);
        } catch (BadArgument e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new BadArgument(new Violation(name, name, "type", "must be true or false, got "
                    + ArgumentValidator.show(raw)), e);
        }
    }

    /** A boolean: {@code true} or {@code false}, and a flag given without a value is true. */
    static Boolean parseBoolean(String raw) {
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "true", "" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("is not true or false");
        };
    }
}
