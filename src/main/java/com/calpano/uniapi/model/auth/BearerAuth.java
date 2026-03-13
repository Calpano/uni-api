package com.calpano.uniapi.model.auth;

import java.util.Optional;

public non-sealed interface BearerAuth extends AuthScheme {
    Optional<String> issuer();
    Optional<String> audience();
}
