package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.auth.ApiKeyAuth;

import java.util.Optional;

public record ApiKeyAuthImpl(
        Optional<String> headerName,
        Optional<String> queryParam
) implements ApiKeyAuth {}
