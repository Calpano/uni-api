package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.SecretDelivery;
import com.calpano.uniapi.model.param.SecretType;

import java.util.List;
import java.util.Optional;

public record SecretTypeImpl(
        Optional<Integer> minLength,
        Optional<Integer> maxLength,
        Optional<String> pattern,
        Optional<String> format,
        List<String> enumValues,
        List<SecretDelivery> delivery
) implements SecretType {}
