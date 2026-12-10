package com.calpano.uniapi.model;

import com.calpano.uniapi.io.ImportOptions;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.ParameterBinding;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.model.core.HttpMethod.*;
import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpPathsTest {

    static Operation getOrder() {
        return operation("getOrder").http(GET, "/orders/{orderId}")
                .param(single("orderId", stringType().build()).binding(ParameterBinding.PATH).required(true).build())
                .build();
    }

    static String error(Operation... ops) {
        ModelBuilder.ApiDefinitionBuilder api = api("shop", "1");
        for (Operation op : ops) api.operation(op);
        return assertThrows(IllegalArgumentException.class, api::build).getMessage();
    }

    @Test
    void aDeclaredPathIsKeptAndADerivedOneIsTheFallback() {
        assertThat(HttpPaths.pathOf(getOrder())).isEqualTo("/orders/{orderId}");
        assertThat(HttpPaths.methodOf(getOrder())).isEqualTo(GET);
        Operation plain = operation("cancel").param(positional(0, stringType().build()).name("id").build()).build();
        assertThat(plain.path()).isNull();
        assertThat(HttpPaths.pathOf(plain)).isEqualTo("/cancel/{id}");
        assertThat(HttpPaths.methodOf(plain)).isEqualTo(POST);
    }

    @Test
    void templates() {
        assertThat(HttpPaths.variables("/a/{x}/b/{y}.json")).containsExactly("x", "y").inOrder();
        assertThat(HttpPaths.variables("/")).isEmpty();
        assertThat(HttpPaths.shape("/orders/{orderId}/items/{n}")).isEqualTo("/orders/{}/items/{}");
        for (String bad : List.of("orders", "/a/{}", "/a/{x", "/a/x}", "/a/{x}/{x}", "/a?b=1", "/a#top"))
            assertThrows(IllegalArgumentException.class, () -> HttpPaths.variables(bad), bad);
    }

    @Test
    void everyVariableNeedsAPathParameter() {
        assertThat(error(operation("getOrder").http(GET, "/orders/{orderId}").build()))
                .isEqualTo("Operation 'getOrder': path /orders/{orderId} has variable 'orderId', but no path parameter of that name");
        assertThat(error(operation("getOrder").http(GET, "/orders/{orderId}")
                .param(single("orderId", stringType().build()).binding(ParameterBinding.QUERY).build()).build()))
                .contains("has variable 'orderId', but no path parameter");
    }

    @Test
    void everyPathParameterNeedsAVariable() {
        assertThat(error(operation("list").http(GET, "/orders")
                .param(positional(0, stringType().build()).name("status").build()).build()))
                .isEqualTo("Operation 'list': path parameter 'status' is not in its path /orders;"
                        + " add it as {status}, or bind the parameter to QUERY, HEADER or BODY");
        // bound elsewhere, a positional parameter is fine
        api("shop", "1").operation(operation("list").http(GET, "/orders")
                .param(positional(0, stringType().build()).name("status").binding(ParameterBinding.QUERY).build()).build()).build();
    }

    @Test
    void aMalformedPathNamesItsOperation() {
        assertThat(error(operation("x").path("orders").build())).isEqualTo("Operation 'x': Path 'orders' must start with '/'");
    }

    @Test
    void routesMustBeDistinctUpToVariableNames() {
        Operation other = operation("fetchOrder").http(GET, "/orders/{id}")
                .param(single("id", stringType().build()).binding(ParameterBinding.PATH).build()).build();
        assertThat(error(getOrder(), other))
                .isEqualTo("Operations 'getOrder' and 'fetchOrder' are both GET /orders/{orderId} (as /orders/{id})");
        // another method on the same path is fine, and so is a literal segment beside a variable
        api("shop", "1").operation(getOrder())
                .operation(operation("deleteOrder").http(DELETE, "/orders/{orderId}")
                        .param(single("orderId", stringType().build()).binding(ParameterBinding.PATH).build()).build())
                .operation(operation("report").http(GET, "/orders/report").build())
                .build();
    }

    @Test
    void aDerivedPathCannotTakeADeclaredOne() {
        assertThat(error(operation("legacy").path("/report").build(), operation("report").build()))
                .isEqualTo("Operations 'legacy' and 'report' are both POST /report");
    }

    @Test
    void groupsDoNotPrefixPaths() {
        ApiDefinition def = api("shop", "1").group(group("orders").operation(getOrder()).build()).build();
        assertThat(OpenApiExporter.toOpenApi(def).getPaths().keySet()).containsExactly("/orders/{orderId}");
    }

    @Test
    void jsonKeepsThePathAndOmitsAnAbsentOne() {
        ApiDefinition def = api("shop", "1").operation(getOrder()).operation(operation("ping").build()).build();
        String json = ModelBuilder.toJson(def);
        assertThat(json).contains("\"path\" : \"/orders/{orderId}\"");
        assertThat(json.split("\"path\"", -1)).hasLength(2);
        assertThat(ModelBuilder.fromJson(json, ApiDefinition.class)).isEqualTo(def);
    }

    static final String FAULTY = """
            openapi: 3.1.0
            info: {title: apps, version: '1'}
            paths:
              /apps/{app_id}/hooks/{hook_id}:
                parameters:
                  - {name: hook_id, in: path, required: true, schema: {type: integer}}
                get:
                  operationId: getHook
                  responses: {'200': {description: OK}}
            """;

    @Test
    void aFaultySpecFailsUnlessTheCallerAllowsTheRepair() {
        var e = assertThrows(IllegalArgumentException.class, () -> OpenApiImporter.fromString(FAULTY));
        assertThat(e).hasMessageThat().contains("has variable 'app_id', but no path parameter");

        Operation op = OpenApiImporter.fromString(FAULTY, ImportOptions.addMissingPathParameters()).operations().get(0);
        assertThat(op.params().stream().map(p -> p.name() + ":" + p.binding() + ":" + p.required()).toList())
                .containsExactly("hook_id:PATH:true", "app_id:PATH:true");
        assertThat(op.path()).isEqualTo("/apps/{app_id}/hooks/{hook_id}");
    }
}
