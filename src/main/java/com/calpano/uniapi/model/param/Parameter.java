package com.calpano.uniapi.model.param;
import org.jspecify.annotations.Nullable;
/**
 * Sealed root of the parameter kind hierarchy; carries the name, description, required flag,
 * optional {@link ParameterSource}, optional {@link ParameterBinding} wire-location hint,
 * and {@code allowNull} flag shared by all parameter kinds.
 * Subtypes: {@link NamedParameter}, {@link PositionalParam}.
 */
public sealed interface Parameter permits NamedParameter, PositionalParam {
    String name();
    @Nullable String description();
    boolean required();
    @Nullable ParameterSource source();
    @Nullable ParameterBinding binding();
    boolean allowNull();
}
