package com.calpano.uniapi.model.core;
/**
 * HTTP verb for a REST endpoint derived from an {@link Operation}.
 * Absent on an operation defaults to {@code POST}; {@code GET} signals safe and idempotent semantics (no side effects, cacheable).
 */
public enum HttpMethod { GET, POST, PUT, PATCH, DELETE, HEAD, OPTIONS }
