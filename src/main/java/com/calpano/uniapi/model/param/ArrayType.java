package com.calpano.uniapi.model.param;
import org.jspecify.annotations.Nullable;
/**
 * An ordered list of values all conforming to the same {@link #items()} {@link ParameterType};
 * maps to a repeated CLI option ({@code --tag a --tag b}), a repeated query param or body array
 * in REST, and an array argument in MCP.
 */
public non-sealed interface ArrayType extends CompositeType {
    ParameterType items();
    int minItems();
    @Nullable Integer maxItems();
    /**
     * Whether a JSON transport (a JSON body, MCP) may send a single item where an array of this type is
     * expected: {@code 5} is taken as {@code [5]} before validation, at any depth. {@code false}, the default.
     * Written as {@code x-uniapi-accept-single: true} in JSON Schema and OpenAPI.
     */
    default boolean acceptSingle() { return false; }

    @Override ArrayType withDescription(@Nullable String description);
}
