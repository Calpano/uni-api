package com.calpano.uniapi.model.param;
import org.jspecify.annotations.Nullable;
/**
 * A {@link Parameter} invoked by name ({@code --name} in CLI, {@code arguments.name} in MCP,
 * query/body/header field in REST); adds an optional {@link #shortAlias()} for CLI single-char flags.
 * Subtypes: {@link Flag}, {@link SingleParam}, {@link ListParam}.
 */
public sealed interface NamedParameter extends Parameter permits Flag, SingleParam, ListParam {
    @Nullable String shortAlias();
}
