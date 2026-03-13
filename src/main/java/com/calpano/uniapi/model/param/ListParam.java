package com.calpano.uniapi.model.param;

import java.util.Optional;

public non-sealed interface ListParam extends NamedParameter {
    ArgumentType itemType();
    Optional<Integer> minSize();
    Optional<Integer> maxSize();
}
