package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.Positional;

import java.util.List;
import java.util.Optional;

public record ArrayTypeImpl(
        Optional<Integer> minItems,
        Optional<Integer> maxItems,
        List<Positional> contents
) implements ArrayType {}
