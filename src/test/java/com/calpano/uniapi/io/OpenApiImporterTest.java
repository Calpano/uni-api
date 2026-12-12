package com.calpano.uniapi.io;

import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.auth.ApiKeyAuth;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.auth.BearerAuth;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static com.google.common.truth.Truth.assertThat;

class OpenApiImporterTest {

    static ApiDefinition api;

    @BeforeAll
    static void load() {
        Path spec = Path.of("src/test/resources/openapi/petstore.yaml");
        api = OpenApiImporter.fromFile(spec);
    }

    @Test
    void apiMetadata() {
        assertThat(api.name()).isEqualTo("Petstore");
        assertThat(api.version()).isEqualTo("1.0");
        assertThat(api.description()).isEqualTo("A sample pet store API");
    }

    @Test
    void operationsGroupedByTag() {
        assertThat(api.operations()).isEmpty();          // all tagged → in groups
        assertThat(api.groups()).hasSize(1);
        OperationGroup petsGroup = api.groups().get(0);
        assertThat(petsGroup.name()).isEqualTo("pets");
        assertThat(petsGroup.operations()).hasSize(4);  // listPets, createPet, getPet, deletePet
    }

    @Test
    void listPetsOperation() {
        Operation listPets = findOp("listPets");
        assertThat(listPets.httpMethod()).isEqualTo(HttpMethod.GET);
        assertThat(listPets.description()).isEqualTo("List all pets");

        // limit query param
        SingleParam limit = (SingleParam) findParam(listPets, "limit");
        assertThat(limit.binding()).isEqualTo(ParameterBinding.QUERY);
        assertThat(limit.required()).isFalse();
        assertThat(limit.type()).isInstanceOf(IntegerType.class);

        // result
        assertThat(listPets.result()).isNotNull();
        assertThat(listPets.result().type()).isInstanceOf(ArrayType.class);
        assertThat(listPets.result().defaultFormat().mediaType()).isEqualTo("application/json");

        // error
        assertThat(listPets.errors()).hasSize(1);
        assertThat(listPets.errors().get(0).httpStatus()).isEqualTo(500);
        assertThat(listPets.errors().get(0).category()).isEqualTo(ErrorCategory.SERVER_ERROR);
    }

    @Test
    void createPetOperation() {
        Operation createPet = findOp("createPet");
        assertThat(createPet.httpMethod()).isEqualTo(HttpMethod.POST);

        SingleParam body = (SingleParam) findParam(createPet, "body");
        assertThat(body.binding()).isEqualTo(ParameterBinding.BODY);
        assertThat(body.required()).isTrue();
        assertThat(api.resolve(body.type())).isInstanceOf(ObjectType.class);

        assertThat(createPet.errors()).hasSize(1);
        assertThat(createPet.errors().get(0).httpStatus()).isEqualTo(422);
        assertThat(createPet.errors().get(0).category()).isEqualTo(ErrorCategory.UNPROCESSABLE);
    }

    @Test
    void getPetOperation() {
        Operation getPet = findOp("getPet");

        SingleParam petId = (SingleParam) findParam(getPet, "petId");
        assertThat(petId.binding()).isEqualTo(ParameterBinding.PATH);
        assertThat(petId.required()).isTrue();

        assertThat(getPet.errors()).hasSize(1);
        assertThat(getPet.errors().get(0).httpStatus()).isEqualTo(404);
        assertThat(getPet.errors().get(0).category()).isEqualTo(ErrorCategory.NOT_FOUND);
    }

    @Test
    void securitySchemes() {
        List<AuthScheme> auth = api.auth();
        assertThat(auth).hasSize(2);
        assertThat(auth.stream().anyMatch(a -> a instanceof BearerAuth)).isTrue();
        assertThat(auth.stream().anyMatch(a -> a instanceof ApiKeyAuth)).isTrue();
    }

    @Test
    void roundTripJson() {
        String json = ModelBuilder.toJson(api);
        ApiDefinition restored = ModelBuilder.fromJson(json, ApiDefinition.class);
        assertThat(restored.name()).isEqualTo(api.name());
        assertThat(restored.groups().get(0).operations()).hasSize(4);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private Operation findOp(String name) {
        return api.groups().stream()
                .flatMap(g -> g.operations().stream())
                .filter(o -> o.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Operation not found: " + name));
    }

    private Parameter findParam(Operation op, String name) {
        return op.params().stream()
                .filter(p -> p.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Param not found: " + name));
    }

    // ── OpenAPI 3.2 shim ──────────────────────────────────────────────────────

    @Test
    void detectsOpenApi32() {
        assertThat(OpenApiImporter.isOpenApi32("openapi: 3.2.0\ninfo: {}\n")).isTrue();
        assertThat(OpenApiImporter.isOpenApi32("openapi: '3.2.1'  # comment\n")).isTrue();
        assertThat(OpenApiImporter.isOpenApi32("info:\n  x: 1\nopenapi: \"3.2.0\"\n")).isTrue();
        assertThat(OpenApiImporter.isOpenApi32("{\"info\":{},\"openapi\":\"3.2.0\"}")).isTrue();
        assertThat(OpenApiImporter.isOpenApi32("  {\n  \"openapi\" : \"3.2.0\"\n}")).isTrue();

        assertThat(OpenApiImporter.isOpenApi32("openapi: 3.1.0\n")).isFalse();
        assertThat(OpenApiImporter.isOpenApi32("swagger: '2.0'\n")).isFalse();
        assertThat(OpenApiImporter.isOpenApi32("info:\n  openapi: 3.2.0\n")).isFalse();  // not top-level
    }

    @Test
    void importsOpenApi32() {
        ApiDefinition imported = OpenApiImporter.fromString("""
                openapi: 3.2.0
                info:
                  title: Three Two
                  version: "1"
                paths:
                  /items/{id}:
                    get:
                      operationId: getItem
                      parameters:
                        - name: id
                          in: path
                          required: true
                          schema: { type: string }
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema: { type: string }
                """);
        assertThat(imported.name()).isEqualTo("Three Two");
        assertThat(imported.operations()).hasSize(1);
        assertThat(imported.operations().get(0).name()).isEqualTo("getItem");
    }

    // ── Named types ($ref) ────────────────────────────────────────────────────

    @Test
    void recursiveSchemaRoundTrips() {
        String spec = """
                openapi: 3.0.3
                info: { title: Tree, version: "1" }
                paths:
                  /nodes:
                    get:
                      operationId: getTree
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema: { $ref: '#/components/schemas/Node' }
                components:
                  schemas:
                    Node:
                      type: object
                      properties:
                        name: { type: string }
                        children:
                          type: array
                          items: { $ref: '#/components/schemas/Node' }
                """;
        ApiDefinition tree = OpenApiImporter.fromString(spec);
        assertThat(tree.operations().get(0).result().type()).isEqualTo(com.calpano.uniapi.model.ParamBuilder.typeRef("Node"));
        ObjectType node = (ObjectType) tree.resolve(com.calpano.uniapi.model.ParamBuilder.typeRef("Node"));
        assertThat(((ArrayType) node.properties().get("children")).items())
                .isEqualTo(com.calpano.uniapi.model.ParamBuilder.typeRef("Node"));

        ApiDefinition again = OpenApiImporter.fromString(OpenApiExporter.toYaml(tree));
        assertThat(again.types()).isEqualTo(tree.types());
    }

    @Test
    void allOfWithASingleRefStaysAReference() {
        ApiDefinition def = OpenApiImporter.fromString("""
                openapi: 3.0.3
                info: { title: T, version: "1" }
                paths:
                  /x:
                    get:
                      operationId: getX
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                                type: object
                                properties:
                                  pet:
                                    description: the pet
                                    allOf: [ { $ref: '#/components/schemas/Pet' } ]
                                  dog:
                                    allOf:
                                      - $ref: '#/components/schemas/Pet'
                                      - properties: { bark: { type: boolean } }
                components:
                  schemas:
                    Pet: { type: object, required: [name], properties: { name: { type: string } } }
                """);
        ObjectType result = (ObjectType) def.resolve(def.operations().get(0).result().type());
        // still a reference, and it keeps the description written next to it
        assertThat(result.properties().get("pet"))
                .isEqualTo(com.calpano.uniapi.model.ParamBuilder.typeRef("Pet").withDescription("the pet"));
        ObjectType dog = (ObjectType) result.properties().get("dog");
        assertThat(dog.properties().keySet()).containsExactly("name", "bark");
        assertThat(dog.required()).containsExactly("name");
    }

    // ── API-wide errors ───────────────────────────────────────────────────────

    @Test
    void responsesEveryOperationRefersToBecomeApiErrors() {
        ApiDefinition spotify = OpenApiImporter.fromFile(Path.of("src/test/resources/openapi/spotify.yaml"));
        assertThat(spotify.errors().stream().map(OperationError::code).toList())
                .containsExactly("HTTP_401", "HTTP_403", "HTTP_429");
        assertThat(spotify.errors().get(0).message()).startsWith("Bad or expired token");
        // and leave the operations
        List<Operation> ops = new java.util.ArrayList<>(spotify.operations());
        spotify.groups().forEach(g -> ops.addAll(g.operations()));
        assertThat(ops).hasSize(97);
        assertThat(ops.stream().flatMap(o -> o.errors().stream()).map(OperationError::resolvedHttpStatus).toList())
                .containsNoneOf(401, 403, 429);
    }

    @Test
    void aResponseSomeOperationsDoNotReferToStaysWithTheOperations() {
        ApiDefinition influx = OpenApiImporter.fromFile(Path.of("src/test/resources/openapi/influxdb-oss.yaml"));
        assertThat(influx.errors()).isEmpty();
        List<Operation> ops = new java.util.ArrayList<>(influx.operations());
        influx.groups().forEach(g -> ops.addAll(g.operations()));
        assertThat(ops.stream().filter(o -> o.errors().stream().anyMatch(e -> e.resolvedHttpStatus() == 500)).count())
                .isGreaterThan(0L);
    }

    @Test
    void anErrorTakesItsCodeFromTheOnlyValueOfItsCodeEnum() {
        ApiDefinition def = OpenApiImporter.fromString("""
                openapi: 3.1.0
                info: { title: t, version: "1" }
                paths:
                  /x:
                    get:
                      operationId: getX
                      responses:
                        "200": { description: ok }
                        "404":
                          description: gone
                          content:
                            application/json:
                              schema: { type: object, properties: { code: { type: string, enum: [GONE] } } }
                        "409":
                          description: either
                          content:
                            application/json:
                              schema: { type: object, properties: { code: { type: string, enum: [A, B] } } }
                        "500": { description: broken }
                """);
        assertThat(def.operations().get(0).errors().stream().map(e -> e.code() + " " + e.resolvedHttpStatus()).toList())
                .containsExactly("GONE 404", "A 409", "B 409", "HTTP_500 500");
        assertThat(def.errors()).isEmpty();
    }
}
