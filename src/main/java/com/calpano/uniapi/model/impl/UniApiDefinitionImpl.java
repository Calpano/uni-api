package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.core.UniApiDefinition;

import java.util.List;
import java.util.Optional;

public record UniApiDefinitionImpl(
        String name,
        String version,
        Optional<String> description,
        List<OperationGroup> groups,
        List<Operation> operations,
        AuthScheme defaultAuth
) implements UniApiDefinition {}
