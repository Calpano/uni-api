package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.ArgumentType;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.Positional;

import java.util.Optional;

public record PositionalImpl(
        String name,
        Optional<String> description,
        boolean allowNull,
        ParameterSource source,
        int position,
        ArgumentType type
) implements Positional {}
