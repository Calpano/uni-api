package com.calpano.uniapi.model.param;

import java.util.Optional;

public sealed interface Parameter permits NamedParameter, Positional {
    String name();
    Optional<String> description();
    boolean allowNull();
    ParameterSource source();

}
