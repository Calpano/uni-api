package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
/**
 * A true/false type; maps to {@code {"type":"boolean"}} in JSON Schema (REST/MCP). On the CLI a single
 * parameter of this type is an option that also works as a bare switch: {@code --dry} means
 * {@code --dry=true}, {@code --dry false} and {@code --dry=false} say false. A {@link Flag} is the switch
 * that takes no value at all.
 *
 * <p>{@link com.calpano.uniapi.model.ParamBuilder#booleanType()} returns the type itself, which has the
 * builder methods of the other types too, so that {@code booleanType().description("…").build()} reads like
 * {@code stringType().description("…").build()}, while {@code single("dry", booleanType())} keeps compiling.
 */
public non-sealed interface BooleanType extends ScalarType {
    @Override BooleanType withDescription(@Nullable String description);

    /** Builder style: this type with that description; the same as {@link #withDescription}. */
    default BooleanType description(String description) {
        return withDescription(description);
    }

    /** The value a parameter of this type gets when it is not given; see {@link ParameterType#defaultValue()}. */
    @Override default @Nullable Boolean defaultValue() { return null; }

    /** Builder style: this type with that default; see {@link ParameterType#defaultValue()}. */
    BooleanType defaultValue(boolean value);

    /** Builder style: the type itself, which needs no building. */
    default BooleanType build() {
        return this;
    }
}
