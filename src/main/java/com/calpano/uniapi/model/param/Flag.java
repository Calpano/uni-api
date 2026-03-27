package com.calpano.uniapi.model.param;
/**
 * A boolean {@link NamedParameter} with no value argument: presence means {@code true},
 * absence means {@code false}; maps to {@code --flag}/{@code --no-flag} in CLI and
 * a {@link BooleanType} argument in MCP and REST.
 */
public non-sealed interface Flag extends NamedParameter {}
