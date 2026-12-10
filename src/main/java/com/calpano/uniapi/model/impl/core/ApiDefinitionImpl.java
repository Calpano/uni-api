package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.core.*;
import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.model.param.ParameterType;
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
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, ParameterType> types
) implements ApiDefinition {
    public ApiDefinitionImpl {
        // absent in JSON written before named types existed
        types = types == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(types));
    }
}
