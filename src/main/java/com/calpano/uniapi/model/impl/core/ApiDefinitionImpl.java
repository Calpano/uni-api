package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.core.*;
import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.validation.Validation;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.ApiDefinition}; the root object passed to transport adapters. Constructed via {@link com.calpano.uniapi.model.ModelBuilder#api(String, String)}. */
public record ApiDefinitionImpl(
    String name, String version, @Nullable String description,
    List<Operation> operations, List<OperationGroup> groups,
    List<AuthScheme> auth,
    List<Resource> resources, List<Prompt> prompts,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, ParameterType> types,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ServerInfo> servers,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable ContactInfo contact,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable LicenseInfo license,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<OperationError> errors,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Parameter> params,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Validation validation
) implements ApiDefinition {
    public ApiDefinitionImpl {
        // absent in JSON written before 2.0.0
        types = types == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(types));
        servers = servers == null ? List.of() : List.copyOf(servers);
        // absent in JSON written before 2.1.0, and when empty
        errors = errors == null ? List.of() : List.copyOf(errors);
        params = params == null ? List.of() : List.copyOf(params);
    }
}
