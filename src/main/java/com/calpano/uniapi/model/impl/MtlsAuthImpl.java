package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.auth.MtlsAuth;

import java.util.Optional;

public record MtlsAuthImpl(Optional<String> truststore) implements MtlsAuth {}
