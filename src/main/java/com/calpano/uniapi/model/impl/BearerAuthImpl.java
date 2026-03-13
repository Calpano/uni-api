package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.auth.BearerAuth;

import java.util.Optional;

public record BearerAuthImpl(
        Optional<String> issuer,
        Optional<String> audience
) implements BearerAuth {}
