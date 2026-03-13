package com.calpano.uniapi.model.core;

import java.util.List;
import java.util.Optional;

public interface OperationGroup {
    String name();
    Optional<String> description();
    List<OperationGroup> nested();
    List<Operation> operations();
}
