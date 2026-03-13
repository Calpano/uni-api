package com.calpano.uniapi.model.auth;

import java.util.Optional;

public non-sealed interface ApiKeyAuth extends AuthScheme {
    Optional<String> headerName();
    Optional<String> queryParam();
}
