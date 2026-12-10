package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.SecretDelivery;
import com.calpano.uniapi.model.param.SecretType;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.SecretType}; the {@code delivery} list controls how the secret reaches the server without exposure. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#secretType()}. */
public record SecretTypeImpl(List<SecretDelivery> delivery,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements SecretType {
    @Override public SecretType withDescription(@Nullable String description) {
        return new SecretTypeImpl(delivery, description);
    }
}
