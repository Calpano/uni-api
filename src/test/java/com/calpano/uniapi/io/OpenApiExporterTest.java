package com.calpano.uniapi.io;

import com.calpano.uniapi.model.AuthBuilder;
import com.calpano.uniapi.model.ModelBuilder2;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.auth.OAuthFlowType;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.ParameterBinding;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static com.google.common.truth.Truth.assertThat;

class OpenApiExporterTest {

    static ApiDefinition petstore;

    @BeforeAll
    static void buildApi() {
        petstore = ModelBuilder2.api("Petstore", "1.0")
                .description("A sample pet store API")
                .auth(AuthBuilder.bearerAuth().build())
                .group(ModelBuilder2.group("pets")
                        .operation(ModelBuilder2.operation("listPets")
                                .httpMethod(HttpMethod.GET)
                                .description("List all pets")
                                .param(ParamBuilder.single("limit", ParamBuilder.integerType().minValue(1).maxValue(100).build())
                                        .binding(ParameterBinding.QUERY).build())
                                .result(ModelBuilder2.result(ParamBuilder.arrayType(ParamBuilder.objectType().build()).build())
                                        .contentType("application/json").build())
                                .error(ModelBuilder2.error("HTTP_500", "Unexpected error").httpStatus(500)
                                        .category(ErrorCategory.SERVER_ERROR).build())
                                .build())
                        .operation(ModelBuilder2.operation("createPet")
                                .httpMethod(HttpMethod.POST)
                                .param(ParamBuilder.single("body", ParamBuilder.objectType()
                                        .property("name", ParamBuilder.stringType().build())
                                        .required("name").build())
                                        .binding(ParameterBinding.BODY).required(true).build())
                                .result(ModelBuilder2.result(ParamBuilder.objectType().build())
                                        .contentType("application/json").build())
                                .error(ModelBuilder2.error("HTTP_422", "Validation error").httpStatus(422)
                                        .category(ErrorCategory.UNPROCESSABLE).build())
                                .build())
                        .operation(ModelBuilder2.operation("getPet")
                                .httpMethod(HttpMethod.GET)
                                .param(ParamBuilder.single("petId", ParamBuilder.stringType().build())
                                        .binding(ParameterBinding.PATH).required(true).build())
                                .result(ModelBuilder2.result(ParamBuilder.objectType().build())
                                        .contentType("application/json").build())
                                .error(ModelBuilder2.error("HTTP_404", "Not found").httpStatus(404)
                                        .category(ErrorCategory.NOT_FOUND).build())
                                .build())
                        .build())
                .build();
    }

    @Test
    void infoMappedCorrectly() {
        OpenAPI out = OpenApiExporter.toOpenApi(petstore);
        assertThat(out.getInfo().getTitle()).isEqualTo("Petstore");
        assertThat(out.getInfo().getVersion()).isEqualTo("1.0");
        assertThat(out.getInfo().getDescription()).isEqualTo("A sample pet store API");
    }

    @Test
    void operationsProduceCorrectPaths() {
        OpenAPI out = OpenApiExporter.toOpenApi(petstore);
        assertThat(out.getPaths()).containsKey("/listPets");
        assertThat(out.getPaths()).containsKey("/createPet");
        assertThat(out.getPaths()).containsKey("/getPet/{petId}");
    }

    @Test
    void httpMethodsAssigned() {
        OpenAPI out = OpenApiExporter.toOpenApi(petstore);
        assertThat(out.getPaths().get("/listPets").getGet()).isNotNull();
        assertThat(out.getPaths().get("/createPet").getPost()).isNotNull();
        assertThat(out.getPaths().get("/getPet/{petId}").getGet()).isNotNull();
    }

    @Test
    void tagsFromGroupName() {
        OpenAPI out = OpenApiExporter.toOpenApi(petstore);
        assertThat(out.getTags()).hasSize(1);
        assertThat(out.getTags().get(0).getName()).isEqualTo("pets");
        PathItem listPets = out.getPaths().get("/listPets");
        assertThat(listPets.getGet().getTags()).containsExactly("pets");
    }

    @Test
    void bearerAuthInComponents() {
        OpenAPI out = OpenApiExporter.toOpenApi(petstore);
        assertThat(out.getComponents()).isNotNull();
        assertThat(out.getComponents().getSecuritySchemes()).containsKey("bearerAuth");
        var scheme = out.getComponents().getSecuritySchemes().get("bearerAuth");
        assertThat(scheme.getType()).isEqualTo(io.swagger.v3.oas.models.security.SecurityScheme.Type.HTTP);
        assertThat(scheme.getScheme()).isEqualTo("bearer");
    }

    @Test
    void globalSecurityRequirement() {
        OpenAPI out = OpenApiExporter.toOpenApi(petstore);
        assertThat(out.getSecurity()).hasSize(1);
        assertThat(out.getSecurity().get(0)).containsKey("bearerAuth");
    }

    @Test
    void errorResponsesMapped() {
        OpenAPI out = OpenApiExporter.toOpenApi(petstore);
        var listPetsOp = out.getPaths().get("/listPets").getGet();
        assertThat(listPetsOp.getResponses()).containsKey("500");
        assertThat(listPetsOp.getResponses().get("500").getDescription()).isEqualTo("Unexpected error");
    }

    @Test
    void yamlIsValidString() {
        String yaml = OpenApiExporter.toYaml(petstore);
        assertThat(yaml).contains("openapi: 3.0.3");
        assertThat(yaml).contains("Petstore");
        assertThat(yaml).contains("listPets");
    }

    @Test
    void importExportRoundTrip() {
        // Export to YAML, then re-import and check key facts survive
        String yaml = OpenApiExporter.toYaml(petstore);
        ApiDefinition reimported = OpenApiImporter.fromString(yaml);
        assertThat(reimported.name()).isEqualTo("Petstore");
        assertThat(reimported.groups()).hasSize(1);
        assertThat(reimported.groups().get(0).name()).isEqualTo("pets");
        assertThat(reimported.groups().get(0).operations()).hasSize(3);
    }

    @Test
    void oauthFlowsMapped() {
        ApiDefinition withOAuth = ModelBuilder2.api("OAuthAPI", "1.0")
                .auth(AuthBuilder.oauthAuth()
                        .flow(AuthBuilder.oauthFlow(OAuthFlowType.CLIENT_CREDENTIALS, "https://auth.example.com/token")
                                .scope("read:data", "Read access").build())
                        .build())
                .operation(ModelBuilder2.operation("getData").httpMethod(HttpMethod.GET).build())
                .build();

        OpenAPI out = OpenApiExporter.toOpenApi(withOAuth);
        assertThat(out.getComponents().getSecuritySchemes()).containsKey("oauth2");
        var scheme = out.getComponents().getSecuritySchemes().get("oauth2");
        assertThat(scheme.getFlows().getClientCredentials()).isNotNull();
        assertThat(scheme.getFlows().getClientCredentials().getTokenUrl())
                .isEqualTo("https://auth.example.com/token");
    }

    @Test
    void importedPetstoreRoundTrips() {
        // Load the petstore fixture, export it, re-import, verify operation count
        ApiDefinition imported = OpenApiImporter.fromFile(Path.of("src/test/resources/openapi/petstore.yaml"));
        String yaml = OpenApiExporter.toYaml(imported);
        ApiDefinition reimported = OpenApiImporter.fromString(yaml);
        long originalOps = imported.groups().stream().mapToLong(g -> g.operations().size()).sum()
                + imported.operations().size();
        long roundTripOps = reimported.groups().stream().mapToLong(g -> g.operations().size()).sum()
                + reimported.operations().size();
        assertThat(roundTripOps).isEqualTo(originalOps);
    }
}
