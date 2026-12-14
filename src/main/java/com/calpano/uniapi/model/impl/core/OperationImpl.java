package com.calpano.uniapi.model.impl.core;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.Parameter;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.Operation}; the single source of truth for one callable unit across REST, CLI, and MCP. Constructed via {@link com.calpano.uniapi.model.ModelBuilder#operation(String)}. */
public record OperationImpl(
    String name, @Nullable String description,
    List<Parameter> params, @Nullable OperationResult result,
    List<OperationError> errors, @Nullable AuthScheme auth,
    @Nullable HttpMethod httpMethod,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String path,
    List<Callback> callbacks,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean deprecated,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> withoutParams,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> withoutErrors,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Effect effect,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean idempotent,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String confirmation
) implements Operation {
    public OperationImpl {
        // absent in JSON written before 2.1.0, and when empty
        withoutParams = withoutParams == null ? List.of() : List.copyOf(withoutParams);
        withoutErrors = withoutErrors == null ? List.of() : List.copyOf(withoutErrors);
    }
    /** The 2.1.0 components: no effect, idempotence or confirmation declared. */
    public OperationImpl(String name, @Nullable String description, List<Parameter> params,
                         @Nullable OperationResult result, List<OperationError> errors, @Nullable AuthScheme auth,
                         @Nullable HttpMethod httpMethod, @Nullable String path, List<Callback> callbacks,
                         boolean deprecated, List<String> withoutParams, List<String> withoutErrors) {
        this(name, description, params, result, errors, auth, httpMethod, path, callbacks, deprecated, withoutParams,
                withoutErrors, null, null, null);
    }
    /** The 2.0.0 components: no API-wide parameter or error left out. */
    public OperationImpl(String name, @Nullable String description, List<Parameter> params,
                         @Nullable OperationResult result, List<OperationError> errors, @Nullable AuthScheme auth,
                         @Nullable HttpMethod httpMethod, @Nullable String path, List<Callback> callbacks,
                         boolean deprecated) {
        this(name, description, params, result, errors, auth, httpMethod, path, callbacks, deprecated, List.of(), List.of());
    }
}
