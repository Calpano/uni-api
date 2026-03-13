package com.calpano.uniapi.model.param;

import java.util.List;

public non-sealed interface ObjectType extends JsonType {
    boolean additionalProperties();
    List<NamedParameter> properties();
}
