package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.param.ArgumentType;

import java.util.Optional;

public record OperationResultImpl(
        ArgumentType type,
        boolean streaming,
        Optional<String> contentType
) implements OperationResult {}
