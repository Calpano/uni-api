package com.calpano.uniapi.model;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.TextView;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.ParameterType;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** Checks and helpers for {@link TextView}s. */
public final class TextViews {

    private TextViews() {}

    /**
     * The type at a dot-separated {@code path} below {@code type}, resolved; {@code type} itself for an
     * empty path. Null where the declared type does not say, such as below an object that allows
     * additional properties.
     */
    public static @Nullable ParameterType typeAt(@Nullable ParameterType type, @Nullable String path, ApiDefinition def) {
        if (type == null) return null;
        ParameterType t = def.resolve(type);
        if (path == null || path.isEmpty()) return t;
        for (String step : path.split("\\.")) {
            if (!(t instanceof ObjectType ot)) return null;
            ParameterType next = ot.properties().get(step);
            if (next == null) return null;
            t = def.resolve(next);
        }
        return t;
    }

    /** Why {@code view} does not fit {@code result}, or null if it does. */
    static @Nullable String whyNot(TextView view, OperationResult result, ApiDefinition def) {
        ParameterType type = def.resolve(result.type());
        if (type instanceof BinaryType) return "the result is binary";
        if (result.streaming()) return "the result is a stream";
        return switch (view.kind()) {
            case JSON -> null;
            case FIELDS -> {
                if (!(type instanceof ObjectType ot)) yield "the result is not an object";
                yield unknown(view.columns(), ot, "field");
            }
            case TABLE -> {
                String path = view.path() == null ? "" : view.path();
                ParameterType at = path.isEmpty() ? type : typeAt(type, path, def);
                if (at == null) {
                    // the declared type cannot say: allowed below an open object, else a wrong path
                    yield open(type, path, def) ? null : "the result has no property " + path;
                }
                if (!(at instanceof ArrayType arr))
                    yield (path.isEmpty() ? "the result" : path) + " is not an array";
                ParameterType items = def.resolve(arr.items());
                if (!(items instanceof ObjectType ot))
                    yield view.columns().isEmpty() ? null
                            : "the items of " + (path.isEmpty() ? "the result" : path) + " are not objects, so it has no columns";
                yield unknown(view.columns(), ot, "column");
            }
        };
    }

    /** Whether the declared type stops at an object with additional properties somewhere along {@code path}. */
    private static boolean open(ParameterType type, String path, ApiDefinition def) {
        ParameterType t = type;
        for (String step : path.split("\\.")) {
            if (!(t instanceof ObjectType ot)) return false;
            ParameterType next = ot.properties().get(step);
            if (next == null) return allowsMore(ot);
            t = def.resolve(next);
        }
        return false;
    }

    private static @Nullable String unknown(List<String> names, ObjectType ot, String what) {
        if (allowsMore(ot)) return null;
        for (String n : names)
            if (!ot.properties().containsKey(n))
                return "no " + what + " '" + n + "'; the properties are " + ot.properties().keySet();
        return null;
    }

    /** Whether an object of this type may have properties it does not declare: said so, or "any object". */
    private static boolean allowsMore(ObjectType ot) {
        Boolean ap = ot.additionalProperties();
        return ap != null ? ap : ot.properties().isEmpty();
    }
}
