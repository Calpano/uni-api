package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.SecretDelivery;
import com.calpano.uniapi.model.param.SecretType;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.SecretType}; the {@code delivery} list controls how the secret reaches the server without exposure. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#secretType()}. */
public record SecretTypeImpl(List<SecretDelivery> delivery) implements SecretType {}
