package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.ParameterSource;

import java.util.Optional;

public record FlagImpl(
        String name,
        Optional<String> description,
        boolean allowNull,
        ParameterSource source,
        Optional<String> shortAlias
) implements Flag {}
