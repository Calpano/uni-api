package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.NumberType;

import java.util.List;
import java.util.Optional;

public record NumberTypeImpl(
        Optional<Double> minValue,
        Optional<Double> maxValue,
        List<Double> enumValues
) implements NumberType {}
