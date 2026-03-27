package com.calpano.uniapi.model.param;
/**
 * A single {@link NamedParameter} of any {@link ParameterType}; the most commonly used parameter kind.
 * Maps to {@code --name value} in CLI, a typed query/body/path/header field in REST (per {@link ParameterBinding}),
 * and {@code arguments.name} in MCP.
 */
public non-sealed interface SingleParam extends NamedParameter {
    ParameterType type();
}
