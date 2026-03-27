package com.calpano.uniapi.io;

import com.calpano.uniapi.model.ModelBuilder2;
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
        assertThat(listPets.result().contentType()).isEqualTo("application/json");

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
        assertThat(body.type()).isInstanceOf(ObjectType.class);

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
        String json = ModelBuilder2.toJson(api);
        ApiDefinition restored = ModelBuilder2.fromJson(json, ApiDefinition.class);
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
}
