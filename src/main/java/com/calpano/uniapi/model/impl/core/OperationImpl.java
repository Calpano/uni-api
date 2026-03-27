package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.Parameter;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.Operation}; the single source of truth for one callable unit across REST, CLI, and MCP. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#operation(String)}. */
public record OperationImpl(
    String name, @Nullable String description,
    List<Parameter> params, @Nullable OperationResult result,
    List<OperationError> errors, @Nullable AuthScheme auth,
    @Nullable HttpMethod httpMethod, List<Callback> callbacks
) implements Operation {}
