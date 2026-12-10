package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.ContactInfo;
import com.calpano.uniapi.model.core.LicenseInfo;
import com.calpano.uniapi.model.core.ServerInfo;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/** The live spec carries the API's description, contact, license, servers and deprecated flags. */
class OpenApiSpecGeneratorMetadataTest {

    static final ApiDefinition DEF = api("meta", "1")
            .description("An API")
            .server(new ServerInfo("https://api.example.com", "Production"))
            .server("http://localhost:8080")
            .contact(new ContactInfo("Team", null, "team@example.com"))
            .license(new LicenseInfo("Apache 2.0", "Apache-2.0", "https://www.apache.org/licenses/LICENSE-2.0"))
            .operation(operation("old").deprecated().build())
            .operation(operation("current").build())
            .build();

    @Test
    @SuppressWarnings("unchecked")
    void infoCarriesDescriptionContactAndLicense() {
        Map<String, Object> info = (Map<String, Object>) new OpenApiSpecGenerator().generate(DEF, "http://localhost:8080").get("info");
        assertThat(info.get("description")).isEqualTo("An API");
        assertThat(info.get("contact")).isEqualTo(Map.of("name", "Team", "email", "team@example.com"));
        // identifier and url are mutually exclusive in OpenAPI 3.1: the identifier wins
        assertThat(info.get("license")).isEqualTo(Map.of("name", "Apache 2.0", "identifier", "Apache-2.0"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveServerFirstThenDeclaredOnesWithoutDuplicates() {
        List<Map<String, Object>> servers =
                (List<Map<String, Object>>) new OpenApiSpecGenerator().generate(DEF, "http://localhost:8080").get("servers");
        assertThat(servers).containsExactly(
                Map.of("url", "http://localhost:8080"),
                Map.of("url", "https://api.example.com", "description", "Production")).inOrder();
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlyDeprecatedOperationsAreMarked() {
        Map<String, Object> paths = (Map<String, Object>) new OpenApiSpecGenerator().generate(DEF, null).get("paths");
        List<Object> deprecated = new ArrayList<>();
        for (Object item : paths.values())
            for (Object op : ((Map<String, Object>) item).values())
                if (op instanceof Map<?, ?> m && Boolean.TRUE.equals(m.get("deprecated"))) deprecated.add(m.get("operationId"));
        assertThat(deprecated).containsExactly("old");
    }
}
