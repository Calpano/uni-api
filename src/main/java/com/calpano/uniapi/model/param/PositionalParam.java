package com.calpano.uniapi.model.param;
/**
 * A {@link Parameter} identified by its {@link #index()} position rather than a name prefix;
 * CLI-native ({@code <file>} positional argument). Maps to a {@link ParameterBinding#PATH} path
 * parameter in REST and a named {@code arguments.name} property in MCP (position is irrelevant there).
 */
public non-sealed interface PositionalParam extends Parameter {
    int index();
    ParameterType type();
}
