package com.calpano.uniapi.io;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.OpenApiSpecGenerator;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.*;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/** A type's {@code description}: in the model, through OpenAPI import and export, and in MCP and the CLI. */
class SchemaDescriptionsTest {

    static final ApiDefinition DEF = api("shop", "1")
            .type("Color", stringType().enumValues("red", "green").description("A paint color").build())
            .type("Pet", objectType().description("An animal in the shop")
                    .property("name", stringType().description("What the pet answers to").build())
                    .property("color", typeRef("Color").withDescription("The color of its fur"))
                    .property("vaccinated", booleanType().withDescription("Whether all shots are done"))
                    .property("tags", arrayType(stringType().description("One tag").build())
                            .description("Free-form labels").build())
                    .build())
            .operation(operation("paint")
                    .param(single("color", typeRef("Color")).build())                       // no own description
                    .param(single("pet", typeRef("Pet")).description("The pet to paint").build())
                    .result(result(typeRef("Pet")).build())
                    .build())
            .build();

    static final IExecutor EXECUTOR = new IExecutor() {
        @Override public ApiDefinition definition() { return DEF; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            return new ExecutionOutcome.Success("painted");
        }
    };

    @Nested
    class Model {

        @Test
        void buildersAndWithDescriptionSetIt() {
            ObjectType pet = (ObjectType) DEF.types().get("Pet");
            assertThat(pet.description()).isEqualTo("An animal in the shop");
            assertThat(pet.properties().get("name").description()).isEqualTo("What the pet answers to");
            assertThat(pet.properties().get("vaccinated").description()).isEqualTo("Whether all shots are done");
            assertThat(((ArrayType) pet.properties().get("tags")).items().description()).isEqualTo("One tag");
            assertThat(integerType().description("n").build().description()).isEqualTo("n");
            assertThat(numberType().description("x").build().description()).isEqualTo("x");
            assertThat(secretType().description("s").build().description()).isEqualTo("s");
            assertThat(blobType().description("b").build().description()).isEqualTo("b");
            assertThat(streamIn().withDescription("in").description()).isEqualTo("in");
            assertThat(streamOut().withDescription("out").description()).isEqualTo("out");
            assertThat(stringType().build().description()).isNull();
        }

        @Test
        void withDescriptionKeepsEverythingElse() {
            StringType s = stringType().minLength(2).pattern("[a-z]+").enumValues("ab", "cd").build();
            StringType described = s.withDescription("letters");
            assertThat(described.withDescription(null)).isEqualTo(s);
            assertThat(described.pattern()).isEqualTo("[a-z]+");
            TypeRef ref = typeRef("Pet").withDescription("mine");
            assertThat(ref.name()).isEqualTo("Pet");
        }

        @Test
        void descriptionOfPrefersTheReferencesOwn() {
            ObjectType pet = (ObjectType) DEF.types().get("Pet");
            assertThat(DEF.descriptionOf(pet.properties().get("color"))).isEqualTo("The color of its fur");
            assertThat(DEF.descriptionOf(typeRef("Color"))).isEqualTo("A paint color");
            assertThat(DEF.descriptionOf(booleanType())).isNull();
        }

        @Test
        void jsonRoundTripKeepsDescriptionsAndOmitsAbsentOnes() {
            assertThat(fromJson(toJson(DEF), ApiDefinition.class)).isEqualTo(DEF);
            assertThat(toJson(stringType().build())).doesNotContain("description");
        }
    }

    @Nested
    class OpenApi {

        @Test
        void exportWritesDescriptionsAlsoNextToRefs() {
            OpenAPI oas = OpenApiExporter.toOpenApi(DEF);
            Schema<?> pet = oas.getComponents().getSchemas().get("Pet");
            assertThat(pet.getDescription()).isEqualTo("An animal in the shop");
            Schema<?> color = (Schema<?>) pet.getProperties().get("color");
            assertThat(color.get$ref()).isEqualTo("#/components/schemas/Color");
            assertThat(color.getDescription()).isEqualTo("The color of its fur");
            assertThat(oas.getComponents().getSchemas().get("Color").getDescription()).isEqualTo("A paint color");
        }

        @Test
        void exportImportRoundTripKeepsEveryTypeDescription() {
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toYaml(DEF));
            assertThat(back.types()).isEqualTo(DEF.types());
            assertThat(OpenApiOracle.validateYaml(OpenApiExporter.toYaml(DEF)).errors()).isEmpty();
        }

        @Test
        void restSpecWritesDescriptions() {
            @SuppressWarnings("unchecked")
            Map<String, Map<String, Object>> schemas = (Map<String, Map<String, Object>>)
                    ((Map<String, Object>) new OpenApiSpecGenerator().generate(DEF, null).get("components")).get("schemas");
            assertThat(schemas.get("Pet").get("description")).isEqualTo("An animal in the shop");
            @SuppressWarnings("unchecked")
            Map<String, Object> color = (Map<String, Object>)
                    ((Map<String, Object>) schemas.get("Pet").get("properties")).get("color");
            assertThat(color).isEqualTo(Map.of("$ref", "#/components/schemas/Color", "description", "The color of its fur"));
        }

        @Test
        void aRefWithADescriptionStaysAReferenceIn31() {
            // swagger-parser's 3.1 resolver would replace this $ref by a copy of Money
            ApiDefinition def = OpenApiImporter.fromString("""
                    openapi: 3.1.0
                    info: { title: t, version: "1" }
                    paths:
                      /pay:
                        post:
                          operationId: pay
                          requestBody:
                            content:
                              application/json:
                                schema:
                                  type: object
                                  properties:
                                    amount:
                                      $ref: '#/components/schemas/Money'
                                      description: What to pay
                          responses: { '204': { description: done } }
                    components:
                      schemas:
                        Money:
                          description: An amount in a currency
                          type: object
                          properties:
                            currency: { type: string, description: ISO 4217 code }
                    """);
            ObjectType body = (ObjectType) def.resolve(((SingleParam) def.operations().get(0).params().get(0)).type());
            assertThat(body.properties().get("amount")).isEqualTo(typeRef("Money").withDescription("What to pay"));
            ObjectType money = (ObjectType) def.types().get("Money");
            assertThat(money.description()).isEqualTo("An amount in a currency");
            assertThat(money.properties().get("currency").description()).isEqualTo("ISO 4217 code");
        }

        @Test
        void externalRefsAreStillResolved(@TempDir Path dir) throws Exception {
            Files.writeString(dir.resolve("pet.yaml"), """
                    type: object
                    description: Lives in another file
                    properties: { name: { type: string } }
                    """);
            Path main = dir.resolve("api.yaml");
            Files.writeString(main, """
                    openapi: 3.1.0
                    info: { title: t, version: "1" }
                    paths:
                      /pet:
                        get:
                          operationId: getPet
                          responses:
                            '200':
                              description: ok
                              content: { application/json: { schema: { $ref: 'pet.yaml' } } }
                    """);
            assertThat(OpenApiImporter.hasExternalRefs(Files.readString(main))).isTrue();
            ApiDefinition def = OpenApiImporter.fromFile(main);
            ParameterType result = def.resolve(def.operations().get(0).result().type());
            assertThat(result).isInstanceOf(ObjectType.class);
            assertThat(result.description()).isEqualTo("Lives in another file");
        }

        @Test
        void onlyNonLocalRefsCountAsExternal() {
            assertThat(OpenApiImporter.hasExternalRefs("schema: { $ref: '#/components/schemas/A' }")).isFalse();
            assertThat(OpenApiImporter.hasExternalRefs("\"$ref\": \"#/components/schemas/A\"")).isFalse();
            assertThat(OpenApiImporter.hasExternalRefs("$ref: common.yaml#/Pet")).isTrue();
            assertThat(OpenApiImporter.hasExternalRefs("\"$ref\":\"https://example.com/a.json\"")).isTrue();
        }
    }

    @Nested
    class Adapters {

        @Test
        void mcpInputSchemaDescribesEveryParameter() {
            String response = new McpHandler(EXECUTOR).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}");
            // named types are referenced under $defs since 2.1.0
            assertThat(response).contains("\"color\":{\"$ref\":\"#/$defs/Color\",\"description\":\"A paint color\"}");
            assertThat(response).contains("\"pet\":{\"$ref\":\"#/$defs/Pet\",\"description\":\"The pet to paint\"}");
        }

        @Test
        void cliHelpFallsBackToTheTypesDescription() {
            StringWriter out = new StringWriter();
            int exit = new UniApiCliRunner(EXECUTOR, new PrintWriter(out), new PrintWriter(out)).run("paint", "--help");
            assertThat(exit).isEqualTo(0);
            assertThat(out.toString()).contains("A paint color");
            assertThat(out.toString()).contains("The pet to paint");
        }
    }
}
