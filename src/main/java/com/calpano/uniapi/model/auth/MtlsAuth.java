package com.calpano.uniapi.model.auth;

import java.util.Optional;

public non-sealed interface MtlsAuth extends AuthScheme {
    Optional<String> truststore();
}
