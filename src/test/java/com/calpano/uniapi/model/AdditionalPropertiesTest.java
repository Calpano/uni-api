package com.calpano.uniapi.model;

import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.ParameterType;
import org.junit.jupiter.api.Test;

import static com.calpano.uniapi.model.ModelBuilder.api;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/** {@code additionalProperties} is three-valued since 2.1.0: allowed, forbidden, or not said. */
class AdditionalPropertiesTest {

    static final ApiDefinition DEF = api("t", "1")
            .type("Open", objectType().property("a", stringType().build()).additionalProperties(true).build())
            .type("Closed", objectType().property("a", stringType().build()).additionalProperties(false).build())
            .type("Unsaid", objectType().property("a", stringType().build()).build())
            .build();

    static Boolean of(ApiDefinition def, String name) {
        return ((ObjectType) def.types().get(name)).additionalProperties();
    }

    @Test void theBuilderLeavesItUnsaid() {
        assertThat(objectType().build().additionalProperties()).isNull();
        assertThat(of(DEF, "Open")).isTrue();
        assertThat(of(DEF, "Closed")).isFalse();
        assertThat(of(DEF, "Unsaid")).isNull();
    }

    @Test void jsonKeepsAllThree() {
        String json = ModelBuilder.toJson(DEF);
        assertThat(json).contains("\"additionalProperties\" : true");
        assertThat(json).contains("\"additionalPropertiesForbidden\" : true");
        assertThat(json).doesNotContain("\"additionalProperties\" : false");
        ApiDefinition back = ModelBuilder.fromJson(json, ApiDefinition.class);
        assertThat(back).isEqualTo(DEF);
        assertThat(of(back, "Closed")).isFalse();
        assertThat(of(back, "Unsaid")).isNull();
    }

    /** 2.0.0 wrote {@code false} for every object, which could not say "not said" either. */
    @Test void falseFrom200ReadsAsUnsaid() {
        String json200 = """
                {"@type":"object","properties":{},"required":[],"additionalProperties":false}""";
        ParameterType t = ModelBuilder.fromJson(json200, ParameterType.class);
        assertThat(((ObjectType) t).additionalProperties()).isNull();
    }

    @Test void openApiKeepsAllThree() {
        String yaml = OpenApiExporter.toYaml(DEF);
        ApiDefinition back = OpenApiImporter.fromString(yaml);
        assertThat(of(back, "Open")).isTrue();
        assertThat(of(back, "Closed")).isFalse();
        assertThat(of(back, "Unsaid")).isNull();
    }

    @Test void aSchemaForAdditionalPropertiesImportsAsAllowed() {
        ApiDefinition def = OpenApiImporter.fromString("""
                openapi: 3.1.0
                info: {title: t, version: "1"}
                paths: {}
                components:
                  schemas:
                    Labels:
                      type: object
                      additionalProperties: {type: string}
                    Strict:
                      type: object
                      properties: {a: {type: string}}
                      additionalProperties: false
                    Merged:
                      allOf:
                        - $ref: '#/components/schemas/Strict'
                        - type: object
                          properties: {b: {type: string}}
                """);
        assertThat(of(def, "Labels")).isTrue();
        assertThat(of(def, "Strict")).isFalse();
        assertThat(of(def, "Merged")).isFalse();
    }
}
