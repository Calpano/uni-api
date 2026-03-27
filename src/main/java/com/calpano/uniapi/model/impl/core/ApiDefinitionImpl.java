package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.core.*;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.ApiDefinition}; the root object passed to transport adapters. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#api(String, String)}. */
public record ApiDefinitionImpl(
    String name, String version, @Nullable String description,
    List<Operation> operations, List<OperationGroup> groups,
    List<AuthScheme> auth,
    List<Resource> resources, List<Prompt> prompts
) implements ApiDefinition {}
