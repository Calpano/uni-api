package com.calpano.uniapi.format;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.Formats.Rendering;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.TextView;
import com.calpano.uniapi.model.param.ParameterType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.format.ResultRenderer.Audience.PROGRAM;
import static com.calpano.uniapi.format.ResultRenderer.Audience.TERMINAL;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TextViewTest {

    static final ParameterType SESSION = objectType()
            .property("pid", integerType().build())
            .property("name", stringType().build())
            .property("cwd", stringType().build())
            .property("features", arrayType(stringType().build()).build())
            .build();

    static final ParameterType LISTING = objectType()
            .property("count", integerType().build())
            .property("scope", stringType().build())
            .property("sessions", arrayType(typeRef("Session")).build())
            .build();

    static ApiDefinition def(TextView view) {
        return api("cc", "1")
                .type("Session", SESSION)
                .operation(operation("list").result(result(LISTING).textView(view).build()).build())
                .build();
    }

    static Map<String, Object> session(int pid, String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pid", pid);
        m.put("name", name);
        m.put("cwd", "/w/" + name);
        m.put("features", List.of("a", "b"));
        return m;
    }

    static final Map<String, Object> VALUE = new LinkedHashMap<>(Map.of());

    static {
        VALUE.put("count", 2);
        VALUE.put("scope", "live");
        VALUE.put("sessions", List.of(session(7, "uni-api"), session(12, "kbase")));
    }

    static String text(TextView view, Object value, ResultRenderer.Audience audience) {
        return ResultRenderer.render(Rendering.TEXT, value, LISTING, view, def(view), audience);
    }

    @Nested
    class Table {

        @Test
        void aTerminalGetsTheOtherScalarsAboveAnAlignedTable() {
            assertThat(text(TextView.table("sessions", "pid", "name"), VALUE, TERMINAL)).isEqualTo("""
                    count:  2
                    scope:  live

                    PID  NAME
                    7    uni-api
                    12   kbase
                    """);
        }

        @Test
        void aPipeGetsOnlyTheRows() {
            assertThat(text(TextView.table("sessions", "pid", "name"), VALUE, PROGRAM))
                    .isEqualTo("7\tuni-api\n12\tkbase\n");
        }

        @Test
        void withoutColumnsEveryDeclaredPropertyIsOne() {
            assertThat(text(TextView.table("sessions"), VALUE, PROGRAM))
                    .isEqualTo("7\tuni-api\t/w/uni-api\t[\"a\",\"b\"]\n12\tkbase\t/w/kbase\t[\"a\",\"b\"]\n");
        }

        @Test
        void aValueWithoutTheArrayFallsBackToTheGenericView() {
            assertThat(text(TextView.table("sessions"), Map.of("count", 0), PROGRAM)).isEqualTo("count\t0\n");
        }
    }

    @Test
    void fieldsShowsTheNamedFieldsInOrder() {
        TextView view = TextView.fields("scope", "count");
        assertThat(text(view, VALUE, TERMINAL)).isEqualTo("scope:  live\ncount:  2\n");
        assertThat(text(view, VALUE, PROGRAM)).isEqualTo("scope\tlive\ncount\t2\n");
    }

    @Test
    void jsonIsPrettyOnATerminalAndOneLineInAPipe() {
        assertThat(text(TextView.json(), VALUE, TERMINAL)).contains("\"scope\" : \"live\"");
        assertThat(text(TextView.json(), Map.of("a", 1), PROGRAM)).isEqualTo("{\"a\":1}\n");
    }

    @Test
    void jsonAndOtherFormatsIgnoreTheView() {
        String json = ResultRenderer.render(Rendering.JSON, Map.of("a", 1), LISTING, TextView.json(),
                def(TextView.json()), PROGRAM);
        assertThat(json).isEqualTo("{\"a\":1}");
    }

    record Report(int done, int total) implements TextPresentable {
        @Override
        public String toString() {
            return done + " of " + total;
        }
    }

    record Counted(int n) implements TextPresentable {
        @Override
        public String toText(ResultRenderer.Audience audience) {
            return audience == TERMINAL ? "Found " + n + "\n" : n + "\n";
        }
    }

    @Test
    void aValuePresentsItselfBeforeADeclaredView() {
        assertThat(text(TextView.json(), new Report(1, 2), TERMINAL)).isEqualTo("1 of 2");
        assertThat(text(TextView.json(), new Counted(3), TERMINAL)).isEqualTo("Found 3\n");
        assertThat(text(TextView.json(), new Counted(3), PROGRAM)).isEqualTo("3\n");
        // a program asking for JSON still gets the fields
        assertThat(ResultRenderer.render(Rendering.JSON, new Report(1, 2), LISTING, null, def(TextView.json()), PROGRAM))
                .isEqualTo("{\"done\":1,\"total\":2}");
    }

    @Nested
    class Checks {

        @Test
        void aColumnMustBeAProperty() {
            var e = assertThrows(IllegalArgumentException.class, () -> def(TextView.table("sessions", "pid", "nope")));
            assertThat(e).hasMessageThat().contains("Operation 'list' cannot have text view table: no column 'nope'");
        }

        @Test
        void aTableNeedsAnArray() {
            var e = assertThrows(IllegalArgumentException.class, () -> def(TextView.table("scope")));
            assertThat(e).hasMessageThat().contains("scope is not an array");
            e = assertThrows(IllegalArgumentException.class, () -> def(TextView.table("missing")));
            assertThat(e).hasMessageThat().contains("the result has no property missing");
        }

        @Test
        void aFieldMustBeAProperty() {
            var e = assertThrows(IllegalArgumentException.class, () -> def(TextView.fields("count", "nope")));
            assertThat(e).hasMessageThat().contains("no field 'nope'");
        }

        @Test
        void anOpenObjectAcceptsAnyColumn() {
            ParameterType open = objectType().additionalProperties(true).build();
            api("x", "1").operation(operation("o").result(result(open)
                    .textView(TextView.table("rows", "a")).build()).build()).build();
        }

        @Test
        void aBinaryResultHasNoTextView() {
            var e = assertThrows(IllegalArgumentException.class, () -> api("x", "1")
                    .operation(operation("o").result(result(blobType().build())
                            .textView(TextView.json()).build()).build()).build());
            assertThat(e).hasMessageThat().contains("the result is binary");
        }
    }

    @Test
    void theViewSurvivesTheJsonOfTheDefinition() {
        ApiDefinition def = def(TextView.table("sessions", "pid", "name"));
        ApiDefinition again = ModelBuilder.fromJson(ModelBuilder.toJson(def), ApiDefinition.class);
        assertThat(again.operations().get(0).result().textView()).isEqualTo(TextView.table("sessions", "pid", "name"));
        assertThat(again).isEqualTo(def);
    }

    @Test
    void theViewSurvivesOpenApi() {
        ApiDefinition def = def(TextView.table("sessions", "pid", "name"));
        String yaml = OpenApiExporter.toYaml(def);
        assertThat(yaml).contains("x-uniapi-text-view");
        ApiDefinition imported = OpenApiImporter.fromString(yaml);
        Operation list = imported.operations().isEmpty()
                ? imported.groups().get(0).operations().get(0) : imported.operations().get(0);
        assertThat(list.result().textView()).isEqualTo(TextView.table("sessions", "pid", "name"));
        ApiDefinition fields = def(TextView.fields("count"));
        ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toYaml(fields));
        Operation op = back.operations().isEmpty() ? back.groups().get(0).operations().get(0) : back.operations().get(0);
        assertThat(op.result().textView()).isEqualTo(TextView.fields("count"));
    }

    @Test
    void theCliShowsTheViewByDefaultAndJsonOnRequest() {
        ApiDefinition def = def(TextView.table("sessions", "pid", "name"));
        IExecutor executor = new IExecutor() {
            public ApiDefinition definition() { return def; }
            public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                return new ExecutionOutcome.Success(VALUE);
            }
        };
        assertThat(cli(executor, true, "list")).isEqualTo("""
                count:  2
                scope:  live

                PID  NAME
                7    uni-api
                12   kbase
                """);
        assertThat(cli(executor, false, "list")).isEqualTo("7\tuni-api\n12\tkbase\n");
        assertThat(cli(executor, false, "list", "--json")).startsWith("{\"count\":2,");
    }

    static String cli(IExecutor executor, boolean terminal, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exit = new UniApiCliRunner(executor, new PrintWriter(out), new PrintWriter(err),
                new ByteArrayInputStream(new byte[0]), terminal, new ByteArrayOutputStream()).run(args);
        assertThat(err.toString()).isEmpty();
        assertThat(exit).isEqualTo(0);
        return out.toString();
    }
}
