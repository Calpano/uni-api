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
    /**
     * A separator that also splits one text value into several, on the transports that have only text:
     * with {@code ","}, {@code --status open,done} on the CLI and {@code ?status=open,done} in a REST query
     * give {@code [open, done]}, as repeating the option or query parameter does. Applied before
     * validation, so each item is checked and canonicalized. {@code null}, the default: no splitting.
     * JSON transports (a JSON body, MCP) send an array and are not split.
     */
    default @Nullable String split() { return null; }
    /**
     * Whether a JSON transport (a JSON body, MCP) may send a single value where the list is expected:
     * {@code "open"} is taken as {@code ["open"]} before validation. {@code false}, the default: a single
     * value is a type error.
     */
    default boolean acceptSingle() { return false; }
}
