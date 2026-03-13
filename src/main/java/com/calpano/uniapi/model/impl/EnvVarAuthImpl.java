package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.auth.EnvVarAuth;

public record EnvVarAuthImpl(String varName) implements EnvVarAuth {}
