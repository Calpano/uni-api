package com.calpano.uniapi.format;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.Formats.Rendering;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.ParameterType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.format.ResultRenderer.Audience.PROGRAM;
import static com.calpano.uniapi.format.ResultRenderer.Audience.TERMINAL;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ResultRendererTest {

    static final ApiDefinition DEF = api("shop", "1")
            .type("Order", objectType()
                    .property("id", integerType().build())
                    .property("item", stringType().build())
                    .property("note", stringType().build())
                    .build())
            .build();
    static final ParameterType ORDERS = arrayType(typeRef("Order")).build();

    static Map<String, Object> order(int id, String item, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("item", item);
        if (note != null) m.put("note", note);
        return m;
    }

    static final List<Map<String, Object>> TWO = List.of(order(1, "tea", "hot, \"strong\""), order(22, "coffee", null));

    static String render(Rendering r, Object value, ParameterType type, ResultRenderer.Audience a) {
        return ResultRenderer.render(r, value, type, DEF, a);
    }

    @Test
    void jsonIsCompactForProgramsAndPrettyForPeople() {
        assertThat(render(Rendering.JSON, Map.of("a", 1), objectType().build(), PROGRAM)).isEqualTo("{\"a\":1}");
        assertThat(render(Rendering.JSON, Map.of("a", 1), objectType().build(), TERMINAL)).contains("\"a\" : 1");
    }

    @Test
    void yaml() {
        assertThat(render(Rendering.YAML, TWO, ORDERS, PROGRAM)).startsWith("- id: 1\n  item: tea\n");
    }

    @Test
    void ndjsonWritesOneItemPerLine() {
        assertThat(render(Rendering.NDJSON, TWO, ORDERS, PROGRAM)).isEqualTo(
                "{\"id\":1,\"item\":\"tea\",\"note\":\"hot, \\\"strong\\\"\"}\n{\"id\":22,\"item\":\"coffee\"}\n");
    }

    @Test
    void csvQuotesAsRfc4180AndFollowsTheDeclaredColumns() {
        assertThat(render(Rendering.CSV, TWO, ORDERS, PROGRAM)).isEqualTo(
                "id,item,note\n1,tea,\"hot, \"\"strong\"\"\"\n22,coffee,\n");
    }

    @Test
    void tsvReplacesTabsAndLineBreaks() {
        assertThat(render(Rendering.TSV, List.of(order(1, "a\tb", "x\ny")), ORDERS, PROGRAM))
                .isEqualTo("id\titem\tnote\n1\ta b\tx y\n");
    }

    @Test
    void csvOfScalars() {
        assertThat(render(Rendering.CSV, List.of("a", "b"), arrayType(stringType().build()).build(), PROGRAM))
                .isEqualTo("value\na\nb\n");
    }

    @Nested
    class Text {

        @Test
        void aTableIsAlignedForPeopleAndTabSeparatedForPrograms() {
            assertThat(render(Rendering.TEXT, TWO, ORDERS, TERMINAL)).isEqualTo(
                    "ID  ITEM    NOTE\n" +
                    "1   tea     hot, \"strong\"\n" +
                    "22  coffee  \n");
            assertThat(render(Rendering.TEXT, TWO, ORDERS, PROGRAM)).isEqualTo(
                    "1\ttea\thot, \"strong\"\n22\tcoffee\t\n");
        }

        @Test
        void anObjectIsOneKeyPerLine() {
            assertThat(render(Rendering.TEXT, order(7, "tea", null), typeRef("Order"), TERMINAL))
                    .isEqualTo("id:    7\nitem:  tea\n");
            assertThat(render(Rendering.TEXT, order(7, "tea", null), typeRef("Order"), PROGRAM))
                    .isEqualTo("id\t7\nitem\ttea\n");
        }

        @Test
        void scalarsAndStringsAreThemselves() {
            assertThat(render(Rendering.TEXT, "line one\nline two\n", stringType().build(), PROGRAM))
                    .isEqualTo("line one\nline two\n");
            assertThat(render(Rendering.TEXT, 42, integerType().build(), TERMINAL)).isEqualTo("42");
            assertThat(render(Rendering.TEXT, null, stringType().build(), TERMINAL)).isEqualTo("");
        }

        @Test
        void nestedValuesAreCompactJson() {
            assertThat(render(Rendering.TEXT, Map.of("tags", List.of("a", "b")), objectType().build(), PROGRAM))
                    .isEqualTo("tags\t[\"a\",\"b\"]\n");
        }

        @Test
        void recordsRenderLikeMaps() {
            record Pet(String name, int age) {}
            assertThat(render(Rendering.TEXT, List.of(new Pet("Rex", 3)), arrayType(objectType().build()).build(), TERMINAL))
                    .isEqualTo("NAME  AGE\nRex   3\n");
        }
    }

    @Nested
    class Validation {

        @Test
        void csvNeedsATable() {
            var e = assertThrows(IllegalArgumentException.class, () -> api("x", "1")
                    .operation(operation("one").result(result(objectType().build()).format(Formats.CSV).build()).build())
                    .build());
            assertThat(e).hasMessageThat().contains("'one' cannot be returned as csv: it is not an array");
            assertThrows(IllegalArgumentException.class, () -> api("x", "1")
                    .operation(operation("nested").result(result(arrayType(objectType()
                            .property("tags", arrayType(stringType().build()).build()).build()).build())
                            .format(Formats.CSV).build()).build())
                    .build());
        }

        @Test
        void ndjsonNeedsAnArrayOrAStream() {
            assertThrows(IllegalArgumentException.class, () -> api("x", "1")
                    .operation(operation("one").result(result(stringType().build()).format(Formats.NDJSON).build()).build())
                    .build());
            api("x", "1").operation(operation("s").result(result(stringType().build())
                    .format(Formats.NDJSON).streaming(true).build()).build()).build();
        }

        @Test
        void binaryResultsDefaultToOctetStreamAndCannotBeJson() {
            Operation op = operation("dl").result(result(blobType().build()).build()).build();
            assertThat(op.result().defaultFormat().mediaType()).isEqualTo("application/octet-stream");
            assertThrows(IllegalArgumentException.class, () -> api("x", "1")
                    .operation(operation("dl").result(result(blobType().build()).format(Formats.JSON).build()).build())
                    .build());
        }

        @Test
        void namesAndMediaTypesAreUnique() {
            assertThrows(IllegalArgumentException.class, () ->
                    result(stringType().build()).format(Formats.JSON).format("application/json").build());
            assertThrows(IllegalArgumentException.class, () ->
                    result(stringType().build()).format(Formats.YAML).format(Formats.rendered("text/yaml", "yaml")).build());
            assertThrows(IllegalArgumentException.class, () -> Formats.rendered("application/pdf", "pdf"));
        }

        @Test
        void mediaTypesMapToFormats() {
            assertThat(Formats.of("text/csv")).isEqualTo(Formats.CSV);
            assertThat(Formats.of("Application/JSON; charset=utf-8")).isEqualTo(Formats.JSON);
            assertThat(Formats.of("application/pdf").producer()).isEqualTo(com.calpano.uniapi.model.core.ResultFormat.Producer.OPERATION);
            assertThat(Formats.nameOf("application/vnd.oai.openapi+json")).isEqualTo("oai-openapi");
            assertThat(Formats.nameOf("text/markdown")).isEqualTo("markdown");
        }
    }
}
