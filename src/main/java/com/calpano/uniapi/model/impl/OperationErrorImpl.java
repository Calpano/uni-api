package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.core.OperationError;

import java.util.Optional;

public record OperationErrorImpl(
        String code,
        String message,
        Optional<Integer> httpStatus,
        Optional<Integer> exitCode,
        boolean mcpIsError
) implements OperationError {}
