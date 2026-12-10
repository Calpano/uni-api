package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
import java.util.List;
/**
 * A sensitive string value that must never be logged, shown in process lists, or passed to LLMs;
 * delivery is controlled by the {@link SecretDelivery} list.
 * In MCP, secrets are always server-side env vars — never in {@code arguments}.
 */
public non-sealed interface SecretType extends ParameterType {
    List<SecretDelivery> delivery();

    @Override SecretType withDescription(@Nullable String description);
}
