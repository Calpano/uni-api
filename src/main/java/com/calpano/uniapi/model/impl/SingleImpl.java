package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.ArgumentType;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.Single;

import java.util.Optional;

public record SingleImpl(
        String name,
        Optional<String> description,
        boolean allowNull,
        ParameterSource source,
        Optional<String> shortAlias,
        ArgumentType type
) implements Single {}
