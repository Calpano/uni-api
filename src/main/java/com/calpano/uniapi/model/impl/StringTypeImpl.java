package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.StringType;

import java.util.List;
import java.util.Optional;

public record StringTypeImpl(
        Optional<Integer> minLength,
        Optional<Integer> maxLength,
        Optional<String> pattern,
        Optional<String> format,
        List<String> enumValues
) implements StringType {}
