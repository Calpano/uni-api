package com.calpano.uniapi.model.param;

import java.util.List;
import java.util.Optional;

public non-sealed interface ArrayType extends JsonType {
    Optional<Integer> minItems();
    Optional<Integer> maxItems();
    List<Positional> contents();
}
