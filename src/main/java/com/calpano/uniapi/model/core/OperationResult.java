package com.calpano.uniapi.model.core;

import com.calpano.uniapi.model.param.ArgumentType;

import java.util.Optional;

public interface OperationResult {
    ArgumentType type();
    boolean streaming();
    Optional<String> contentType();
}
