package com.calpano.uniapi.model.core;

import com.calpano.uniapi.model.auth.AuthScheme;

import java.util.List;
import java.util.Optional;

public interface UniApiDefinition {
    String name();
    String version();
    Optional<String> description();
    List<OperationGroup> groups();
    List<Operation> operations();
    AuthScheme defaultAuth();
}
