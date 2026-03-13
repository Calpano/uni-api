package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.NamedParameter;
import com.calpano.uniapi.model.param.ObjectType;

import java.util.List;

public record ObjectTypeImpl(
        boolean additionalProperties,
        List<NamedParameter> properties
) implements ObjectType {}
