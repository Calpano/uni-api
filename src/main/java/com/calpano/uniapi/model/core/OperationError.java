package com.calpano.uniapi.model.core;

import java.util.Optional;

public interface OperationError {
    String code();
    String message();
    Optional<Integer> httpStatus();
    Optional<Integer> exitCode();
    boolean mcpIsError();
}
