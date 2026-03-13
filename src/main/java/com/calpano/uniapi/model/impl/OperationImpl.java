package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.param.Parameter;

import java.util.List;
import java.util.Optional;

public record OperationImpl(
        String name,
        Optional<String> description,
        List<Parameter> parameters,
        OperationResult result,
        List<OperationError> errors,
        Optional<AuthScheme> authOverride
) implements Operation {}
