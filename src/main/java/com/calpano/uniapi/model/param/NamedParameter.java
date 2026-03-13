package com.calpano.uniapi.model.param;

import java.util.Optional;

public sealed interface NamedParameter extends Parameter permits Flag, Single, ListParam {
    Optional<String> shortAlias();
}
