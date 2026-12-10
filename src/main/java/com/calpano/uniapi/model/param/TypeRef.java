package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;

/**
 * A reference, by name, to a type registered in {@link com.calpano.uniapi.model.core.ApiDefinition#types()}.
 *
 * <p>Named types are shared: a type used in many places is defined once and referenced everywhere
 * else, and a type may refer to itself, directly or through others, which an inline type cannot.
 * Maps to {@code $ref: '#/components/schemas/<name>'} in OpenAPI. Adapters that need the
 * structure behind a reference call {@link com.calpano.uniapi.model.core.ApiDefinition#resolve(ParameterType)}.
 */
public non-sealed interface TypeRef extends ParameterType {
    /** Name of the referenced type in {@link com.calpano.uniapi.model.core.ApiDefinition#types()}. */
    String name();

    @Override TypeRef withDescription(@Nullable String description);
}
