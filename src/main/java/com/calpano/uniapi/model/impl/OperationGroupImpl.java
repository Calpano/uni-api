package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;

import java.util.List;
import java.util.Optional;

public record OperationGroupImpl(
        String name,
        Optional<String> description,
        List<OperationGroup> nested,
        List<Operation> operations
) implements OperationGroup {}
