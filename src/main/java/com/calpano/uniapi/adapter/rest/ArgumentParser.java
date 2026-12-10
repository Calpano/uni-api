package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.StringType;

import java.util.Locale;

/**
 * Turns a path, query, header or cookie value, which HTTP delivers as text, into the value of its
 * declared type, as a JSON body would have it: {@code Integer} or {@code Long}, {@code Double},
 * {@code Boolean}, or the text. A value that is not of its type is an {@link IllegalArgumentException},
 * which the server answers with 400.
 */
public final class ArgumentParser {

    private ArgumentParser() {}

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
                case StringType st when !st.enumValues().isEmpty() && !st.enumValues().contains(raw) ->
                        throw new IllegalArgumentException("must be one of " + String.join(", ", st.enumValues()));
                default -> raw;
            };
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Parameter '" + name + "': '" + raw + "' is not a "
                    + (type instanceof IntegerType ? "whole number" : "number"), e);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Parameter '" + name + "': '" + raw + "' " + e.getMessage(), e);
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
