package com.calpano.uniapi.model.core;

import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.param.Parameter;

import java.util.List;
import java.util.Optional;

public interface Operation {
    String name();
    Optional<String> description();
    List<Parameter> parameters();
    OperationResult result();
    List<OperationError> errors();
    Optional<AuthScheme> authOverride();
}
