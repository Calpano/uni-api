package com.calpano.uniapi.adapter;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.OpenApiSpecGenerator;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/** Every adapter sees through a {@link com.calpano.uniapi.model.param.TypeRef} to the named type. */
class NamedTypesAdaptersTest {

    static final ApiDefinition DEF = api("shop", "1")
            .type("Color", stringType().enumValues("red", "green").build())
            .type("Pet", objectType()
                    .property("name", stringType().build())
                    .property("color", typeRef("Color"))
                    .property("friends", arrayType(typeRef("Pet")).build())
                    .build())
            .operation(operation("paint")
                    .param(single("color", typeRef("Color")).build())
                    .param(single("pet", typeRef("Pet")).build())
                    .result(result(typeRef("Pet")).build())
                    .build())
            .build();

    static final IExecutor EXECUTOR = new IExecutor() {
        @Override public ApiDefinition definition() { return DEF; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            return new ExecutionOutcome.Success("painted " + args.get("color"));
        }
    };

    @Test
    @SuppressWarnings("unchecked")
    void restSpecHasComponentsAndRefs() {
        Map<String, Object> spec = new OpenApiSpecGenerator().generate(DEF, "http://localhost");
        Map<String, Object> schemas = (Map<String, Object>) ((Map<String, Object>) spec.get("components")).get("schemas");
        // the API's types, then the error body every error response refers to
        assertThat(schemas.keySet()).containsExactly("Color", "Pet", "Error").inOrder();

        Map<String, Object> pet = (Map<String, Object>) schemas.get("Pet");
        Map<String, Object> friends = (Map<String, Object>) ((Map<String, Object>) pet.get("properties")).get("friends");
        assertThat(friends.get("items")).isEqualTo(Map.of("$ref", "#/components/schemas/Pet"));
    }

    @Test
    void cliResolvesTheReferencedType() {
        StringWriter out = new StringWriter();
        int exit = new UniApiCliRunner(EXECUTOR, new PrintWriter(out), new PrintWriter(out))
                .run("paint", "--help");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("<red|green>");  // the enum behind typeRef("Color")
        assertThat(out.toString()).contains("<json>");       // the object behind typeRef("Pet")
    }

    @Test
    void mcpToolSchemaUsesTheReferencedType() {
        String response = new McpHandler(EXECUTOR).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}");
        // named types under $defs, with their constraints (argument validation, 2.1.0)
        assertThat(response).contains("\"color\":{\"$ref\":\"#/$defs/Color\"}");
        assertThat(response).contains("\"pet\":{\"$ref\":\"#/$defs/Pet\"}");
        assertThat(response).contains("\"Color\":{\"type\":\"string\",\"enum\":[\"red\",\"green\"]}");
        assertThat(response).contains("\"Pet\":{\"type\":\"object\"");
    }
}
