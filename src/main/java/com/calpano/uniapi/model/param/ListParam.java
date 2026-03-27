package com.calpano.uniapi.model.param;
import org.jspecify.annotations.Nullable;
/**
 * A {@link NamedParameter} carrying a list of same-typed values; maps to repeated
 * {@code --option a --option b} in CLI, repeated query params or a body array in REST,
 * and an {@link ArrayType} argument in MCP.
 */
public non-sealed interface ListParam extends NamedParameter {
    ParameterType itemType();
    int minSize();
    @Nullable Integer maxSize();
}
