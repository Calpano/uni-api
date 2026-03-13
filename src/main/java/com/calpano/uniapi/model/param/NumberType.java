package com.calpano.uniapi.model.param;

import java.util.List;
import java.util.Optional;

public non-sealed interface NumberType extends JsonType {
    Optional<Double> minValue();
    Optional<Double> maxValue();
    List<Double> enumValues();
}
