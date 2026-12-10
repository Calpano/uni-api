package com.calpano.uniapi.model.param;
import java.util.List;
import org.jspecify.annotations.Nullable;
/**
 * A UTF-8 string value with optional length bounds, a regex {@link #pattern()}, a semantic
 * {@link #format()} hint (e.g. {@code "date"}, {@code "email"}, {@code "uri"}), and an
 * allow-list of {@link #enumValues()} that enables tab-completion in CLI and enum validation in MCP.
 */
public non-sealed interface StringType extends ScalarType {
    @Nullable Integer minLength();
    @Nullable Integer maxLength();
    @Nullable String pattern();
    /** Semantic format hint: "date", "date-time", "email", "uri", "uuid". */
    @Nullable String format();
    List<String> enumValues();

    @Override StringType withDescription(@Nullable String description);
}
