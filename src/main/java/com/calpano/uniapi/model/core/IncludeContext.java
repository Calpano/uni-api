package com.calpano.uniapi.model.core;
/**
 * Controls which MCP server context is injected into the LLM call requested by a {@link SamplingConfig};
 * has no REST or CLI equivalent.
 */
public enum IncludeContext { NONE, THIS_SERVER, ALL_SERVERS }
