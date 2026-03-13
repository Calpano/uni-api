package com.calpano.uniapi.model.param;

import java.util.List;
import java.util.Optional;

public non-sealed interface StringType extends JsonType {
    Optional<Integer> minLength();
    Optional<Integer> maxLength();
    Optional<String> pattern();
    Optional<String> format();
    List<String> enumValues();
}
