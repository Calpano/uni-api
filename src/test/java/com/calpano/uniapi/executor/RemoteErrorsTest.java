package com.calpano.uniapi.executor;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.ErrorCategory;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.ServerSocket;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * A {@link RemoteRestExecutor} against uni-api's own server: a remote failure is the failure the
 * operation declares, with its code, message and exit code, as if it had run locally.
 */
class RemoteErrorsTest {

    static final String LOOPBACK = "127.0.0.1";

    static final OperationError NOT_FOUND = error("NOT_FOUND", "No such user").httpStatus(404).exitCode(2).build();
    static final OperationError REFUSED = error("REFUSED", "Refused").httpStatus(403).exitCode(4).build();
    static final OperationError GONE = error("GONE", "Gone").httpStatus(410).exitCode(6).build();

    static final ApiDefinition DEF = api("users", "1")
            .operation(operation("user")
                    .param(single("name", stringType().build()).required(true).build())
                    .result(result(objectType().additionalProperties(true).build()).build())
                    .error(NOT_FOUND).error(REFUSED).error(GONE)
                    .build())
            .operation(operation("crash").result(result(stringType().build()).build()).build())
            .operation(operation("forget").build())
            .build();

    /** The server side: answers by name. */
    static final IExecutor LOCAL = new IExecutor() {
        public ApiDefinition definition() { return DEF; }
        public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            return switch (op.name()) {
                case "user" -> switch (String.valueOf(args.get("name"))) {
                    case "max" -> new ExecutionOutcome.Success(Map.of("name", "max", "id", 7));
                    case "root" -> new ExecutionOutcome.Failure(error("REFUSED", "root is not for you")
                            .httpStatus(403).build());
                    // a code the operation does not declare, with the status of one it does
                    case "old" -> new ExecutionOutcome.Failure(error("EXPIRED", "old is expired").httpStatus(410).build());
                    default -> new ExecutionOutcome.Failure(error("NOT_FOUND", "No user " + args.get("name"))
                            .httpStatus(404).build());
                };
                case "crash" -> throw new IllegalStateException("boom");
                default -> new ExecutionOutcome.Success(null);
            };
        }
    };

    static UniApiRestServer server;
    static RemoteRestExecutor remote;

    // ── API-wide errors ───────────────────────────────────────────────────────

    /** Errors declared on the API, one operation that overrides one and adds one of a shared status. */
    static final ApiDefinition WIDE = api("wide", "1")
            .error(error("BAD_REQUEST", "Bad request").httpStatus(400).exitCode(3).build())
            .error(error("CONFLICT", "Conflict").httpStatus(409).exitCode(7).build())
            .error(error(StandardErrors.UNREACHABLE, "Not running").exitCode(5).build())
            .operation(operation("plain")
                    .param(single("code", stringType().build()).build())
                    .param(single("status", integerType().build()).build())
                    .build())
            .operation(operation("own")
                    .param(single("code", stringType().build()).build())
                    .param(single("status", integerType().build()).build())
                    .error(error("BAD_REQUEST", "Own bad request").httpStatus(400).exitCode(4).build())
                    .error(error("LOCKED", "Locked").httpStatus(409).exitCode(8).build())
                    .build())
            .build();

    /** The client's view: also an operation whose answer is JSON that does not parse. */
    static final ApiDefinition WIDE_CLIENT = api("wide", "1")
            .error(WIDE.errors().get(0)).error(WIDE.errors().get(1)).error(WIDE.errors().get(2))
            .operation(WIDE.operations().get(0)).operation(WIDE.operations().get(1))
            .operation(operation("broken").http(HttpMethod.GET, "/broken")
                    .result(result(objectType().additionalProperties(true).build()).build()).build())
            .build();

    /** Fails with the code and status it is given. */
    static final IExecutor WIDE_LOCAL = new IExecutor() {
        public ApiDefinition definition() { return WIDE; }
        public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            return new ExecutionOutcome.Failure(error(String.valueOf(args.get("code")), "failed")
                    .httpStatus(((Number) args.get("status")).intValue()).build());
        }
    };

    static UniApiRestServer wideServer;
    static RemoteRestExecutor wide;

    @BeforeAll
    static void start() {
        server = new UniApiRestServer(LOCAL).start(LOOPBACK, 0);
        remote = new RemoteRestExecutor(DEF, "http://" + LOOPBACK + ":" + server.port());
        wideServer = new UniApiRestServer(WIDE_LOCAL)
                .routes(cfg -> cfg.routes.get("/broken", ctx -> ctx.contentType("application/json").result("{not json")))
                .start(LOOPBACK, 0);
        wide = new RemoteRestExecutor(WIDE_CLIENT, "http://" + LOOPBACK + ":" + wideServer.port());
    }

    @AfterAll
    static void stop() {
        server.stop();
        wideServer.stop();
    }

    static OperationError wideFailure(String op, String code, int status) {
        Operation operation = WIDE_CLIENT.operations().stream().filter(o -> o.name().equals(op)).findFirst().orElseThrow();
        return failure(wide.execute(operation, Map.of("code", code, "status", status)));
    }

    @Test
    void aRemoteErrorOfAnApiWideCodeTakesItsExitCode() {
        OperationError e = wideFailure("plain", "BAD_REQUEST", 400);
        assertThat(e.code()).isEqualTo("BAD_REQUEST");
        assertThat(e.resolvedExitCode()).isEqualTo(3);
    }

    @Test
    void aRemote400WithoutADeclaredCodeMapsToTheApiWideError() {
        OperationError e = wideFailure("plain", "WHATEVER", 400);
        assertThat(e.code()).isEqualTo("WHATEVER");
        assertThat(e.resolvedExitCode()).isEqualTo(3);
    }

    @Test
    void anOperationsOwnCodeWinsOverTheApis() {
        assertThat(wideFailure("own", "BAD_REQUEST", 400).resolvedExitCode()).isEqualTo(4);
        assertThat(wideFailure("own", "WHATEVER", 400).resolvedExitCode()).isEqualTo(4);
    }

    @Test
    void statusMatchingGoesLevelByLevel() {
        // the operation's LOCKED decides 409 for it, though the API has CONFLICT at 409 too
        assertThat(wideFailure("own", "X", 409).resolvedExitCode()).isEqualTo(8);
        // an operation without its own 409 gets the API's
        assertThat(wideFailure("plain", "X", 409).resolvedExitCode()).isEqualTo(7);
        // a standard error is matched by code only: a remote 404 is not UNKNOWN_OPERATION
        OperationError notFound = wideFailure("plain", "X", 404);
        assertThat(notFound.resolvedExitCode()).isEqualTo(1);
    }

    @Test
    void unreachableIsAsTheApiDeclaresIt() throws Exception {
        int free;
        try (ServerSocket s = new ServerSocket(0)) {
            free = s.getLocalPort();
        }
        var nowhere = new RemoteRestExecutor(WIDE_CLIENT, "http://" + LOOPBACK + ":" + free);
        OperationError e = failure(nowhere.execute(WIDE_CLIENT.operations().get(0), Map.of("code", "X", "status", 400)));
        assertThat(e.code()).isEqualTo("UNREACHABLE");
        assertThat(e.resolvedExitCode()).isEqualTo(5);
        assertThat(e.resolvedHttpStatus()).isEqualTo(503);
        assertThat(e.message()).contains(LOOPBACK + ":" + free);
    }

    @Test
    void anAnswerThatDoesNotParseIsABadResponseAt502() {
        Operation broken = WIDE_CLIENT.operations().stream().filter(o -> o.name().equals("broken")).findFirst().orElseThrow();
        OperationError e = failure(wide.execute(broken, Map.of()));
        assertThat(e.code()).isEqualTo(StandardErrors.BAD_RESPONSE.code());
        assertThat(e.resolvedHttpStatus()).isEqualTo(502);
        assertThat(e.resolvedExitCode()).isEqualTo(1);
    }

    static Operation op(String name) {
        return DEF.operations().stream().filter(o -> o.name().equals(name)).findFirst().orElseThrow();
    }

    static OperationError failure(ExecutionOutcome outcome) {
        assertThat(outcome).isInstanceOf(ExecutionOutcome.Failure.class);
        return ((ExecutionOutcome.Failure) outcome).error();
    }

    @Test
    void aSuccessIsTheParsedValueWithOrWithoutAFormat() {
        Object plain = ((ExecutionOutcome.Success) remote.execute(op("user"), Map.of("name", "max"))).value();
        Object formatted = ((ExecutionOutcome.Success) remote.execute(op("user"), Map.of("name", "max"),
                op("user").result().defaultFormat())).value();
        assertThat(plain).isEqualTo(Map.of("name", "max", "id", 7));
        assertThat(formatted).isEqualTo(plain);
    }

    @Test
    void noResultIsNull() {
        assertThat(((ExecutionOutcome.Success) remote.execute(op("forget"), Map.of())).value()).isNull();
    }

    @Test
    void aDeclaredErrorKeepsItsCodeMessageAndExitCode() {
        OperationError e = failure(remote.execute(op("user"), Map.of("name", "nobody")));
        assertThat(e.code()).isEqualTo("NOT_FOUND");
        assertThat(e.message()).isEqualTo("No user nobody");
        assertThat(e.resolvedHttpStatus()).isEqualTo(404);
        assertThat(e.resolvedExitCode()).isEqualTo(2);
        assertThat(failure(remote.execute(op("user"), Map.of("name", "root"))).resolvedExitCode()).isEqualTo(4);
    }

    @Test
    void anUndeclaredCodeTakesTheExitCodeOfTheErrorWithItsStatus() {
        OperationError e = failure(remote.execute(op("user"), Map.of("name", "old")));
        assertThat(e.code()).isEqualTo("EXPIRED");
        assertThat(e.resolvedExitCode()).isEqualTo(6);
    }

    @Test
    void aServerErrorIsAServerError() {
        OperationError e = failure(remote.execute(op("crash"), Map.of()));
        assertThat(e.resolvedHttpStatus()).isEqualTo(500);
        assertThat(e.category()).isEqualTo(ErrorCategory.SERVER_ERROR);
        assertThat(e.message()).doesNotContain("{");
    }

    @Test
    void anUnknownOperationIsReportedInTheErrorShape() {
        Operation ghost = operation("ghost").build();
        OperationError e = failure(remote.execute(ghost, Map.of()));
        assertThat(e.code()).isEqualTo("UNKNOWN_OPERATION");
        assertThat(e.message()).contains("ghost");
    }

    @Test
    void noServerIsUnreachableAndSaysWhere() throws Exception {
        int free;
        try (ServerSocket s = new ServerSocket(0)) {
            free = s.getLocalPort();
        }
        var nowhere = new RemoteRestExecutor(DEF, "http://" + LOOPBACK + ":" + free);
        OperationError e = failure(nowhere.execute(op("user"), Map.of("name", "max")));
        assertThat(e.code()).isEqualTo(RemoteRestExecutor.UNREACHABLE);
        assertThat(e.message()).contains(LOOPBACK + ":" + free);
        assertThat(e.message()).doesNotContain("null");
        assertThat(e.category()).isEqualTo(ErrorCategory.SERVICE_UNAVAILABLE);
    }

    @Test
    void theCliOverTheWireExitsAsLocally() {
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exit = new UniApiCliRunner(remote, new PrintWriter(out), new PrintWriter(err),
                new ByteArrayInputStream(new byte[0]), false, new ByteArrayOutputStream())
                .run("user", "--name", "nobody");
        assertThat(exit).isEqualTo(2);
        assertThat(err.toString()).contains("NOT_FOUND");
        assertThat(err.toString()).contains("No user nobody");
        assertThat(err.toString()).doesNotContain("{\"code\"");
    }
}
