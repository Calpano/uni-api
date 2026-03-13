package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.ArgumentType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.ParameterSource;

import java.util.Optional;

public record ListParamImpl(
        String name,
        Optional<String> description,
        boolean allowNull,
        ParameterSource source,
        Optional<String> shortAlias,
        ArgumentType itemType,
        Optional<Integer> minSize,
        Optional<Integer> maxSize
) implements ListParam {}
