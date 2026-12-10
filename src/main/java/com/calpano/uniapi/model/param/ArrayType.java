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

    @Override ArrayType withDescription(@Nullable String description);
}
