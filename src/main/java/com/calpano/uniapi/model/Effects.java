package com.calpano.uniapi.model;

import com.calpano.uniapi.model.core.Effect;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import org.jspecify.annotations.Nullable;

/**
 * The {@link Effect} of an operation, and whether it is idempotent: as declared, else as its HTTP method says.
 * See {@code doc/features/cli-conventions.adoc}.
 */
public final class Effects {

    private Effects() {}

    /**
     * The declared effect; without one, from the HTTP method: {@code GET}, {@code HEAD} and {@code OPTIONS} read,
     * {@code PUT} and {@code PATCH} change, {@code DELETE} is destructive. Null where neither says it: {@code POST}, and
     * no method at all (which REST serves as {@code POST}), may do anything.
     */
    public static @Nullable Effect of(Operation op) {
        if (op.effect() != null) return op.effect();
        HttpMethod method = op.httpMethod();
        if (method == null) return null;
        return switch (method) {
            case GET, HEAD, OPTIONS -> Effect.READ;
            case PUT, PATCH -> Effect.CHANGE;
            case DELETE -> Effect.DESTRUCTIVE;
            case POST -> null;
        };
    }

    /** Whether the operation changes state, as {@link #of} says: then the CLI asks before it runs. */
    public static boolean changesState(Operation op) {
        Effect effect = of(op);
        return effect == Effect.CHANGE || effect == Effect.DESTRUCTIVE;
    }

    /**
     * Whether calling the operation twice has the effect of calling it once: as declared; else true for a reading
     * operation and for {@code PUT} and {@code DELETE}, as HTTP defines them; null where nothing says it.
     */
    public static @Nullable Boolean idempotent(Operation op) {
        if (op.idempotent() != null) return op.idempotent();
        if (of(op) == Effect.READ) return true;
        HttpMethod method = op.httpMethod();
        return method == HttpMethod.PUT || method == HttpMethod.DELETE ? Boolean.TRUE : null;
    }
}
