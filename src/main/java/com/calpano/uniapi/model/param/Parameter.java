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
    /**
     * The value the executor gets when the caller does not give this parameter, as a JSON value ({@code String},
     * {@code Number}, {@code Boolean}, {@code List}, {@code Map}); {@code null} for none. Else the type's
     * {@link ParameterType#defaultValue()} applies. A parameter with a default need not be given. On the CLI,
     * whose executor gets text, the default arrives as its text.
     */
    default @Nullable Object defaultValue() { return null; }
}
