package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.IntegerType;

import java.util.List;
import java.util.Optional;

public record IntegerTypeImpl(
        Optional<Double> minValue,
        Optional<Double> maxValue,
        List<Double> enumValues
) implements IntegerType {}
