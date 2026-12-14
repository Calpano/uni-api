package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.adapter.StdStreams;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.format.FormatNegotiator;
import com.calpano.uniapi.format.ResultOutput;
import com.calpano.uniapi.format.ResultRenderer;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.model.param.AnyType;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BlobType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SecretDelivery;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StreamInType;
import com.calpano.uniapi.model.param.StreamOutType;
import com.calpano.uniapi.model.param.StringType;
import com.calpano.uniapi.validation.ArgumentErrors;
import com.calpano.uniapi.executor.Rendered;
import com.calpano.uniapi.validation.ArgumentValidator;
import com.calpano.uniapi.validation.Arguments;
import com.calpano.uniapi.validation.Enums;
import com.calpano.uniapi.validation.JsonText;
import com.calpano.uniapi.validation.Suggestions;
import com.calpano.uniapi.validation.TextArguments;
import com.calpano.uniapi.validation.SplitItems;
import com.calpano.uniapi.validation.Validation;
import com.calpano.uniapi.validation.Violation;
import com.calpano.uniapi.validation.WholeCharacters;
import picocli.AutoComplete;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.IGetter;
import picocli.CommandLine.Model.ISetter;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;

import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.LinkedHashMap;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

public class UniApiCliRunner {

    private final IExecutor executor;
    private final PrintWriter out;
    /** Not final: {@link #errorCharset} puts a writer before it that escapes what its charset cannot encode. */
    private PrintWriter err;
    /** Used to resolve {@code -} (stdin sentinel) for {@link StreamInType} parameters. */
    private final InputStream in;
    /** Whether {@code out} is a terminal: then results are shown for people, else for programs. */
    private final boolean terminal;
    /** Where binary results go; {@code out} is a character stream and would corrupt them. */
    private final @Nullable OutputStream bytesOut;
    /**
     * The charset {@code out} encodes in, where it is known ({@link #forSystem}, {@link #outputCharset}): JSON results
     * then write each character it cannot encode as a {@code \\uXXXX} escape. Null where unknown.
     */
    private java.nio.charset.@Nullable Charset outCharset;
    /**
     * The charset {@code err} encodes in, where it is known ({@link #forSystem}, {@link #errorCharset}): a character
     * it cannot encode is written as {@code \\uXXXX}, and a dash hint names a dash by its code point. Null where
     * unknown. Decided 2026-12-12 (round-33 feedback).
     */
    private java.nio.charset.@Nullable Charset errCharset;
    /** Whether {@code @file} arguments are replaced by the file's content; off unless {@link #expandAtFiles(boolean)}. */
    private boolean expandAtFiles = false;
    /** Commands the application handles itself ({@code serve}, {@code mcp}), by name; see {@link #extraCommand}. */
    private final Map<String, ExtraCommand> extraCommands = new LinkedHashMap<>();

    /**
     * Whether a person answers at standard input: then a command that changes state asks before it runs ({@code [y/N]});
     * otherwise it fails with {@code CONFIRMATION_REQUIRED} unless given {@code -y}. See {@link #interactive(boolean)}.
     */
    private boolean interactive;
    /**
     * Of the current {@link #run}: JSON output asked for ({@code --json}, {@code --format json}), so that an error is
     * a JSON object on standard error, {@code {"error": {"code": …, "message": …}}}, and no {@code Try} line follows.
     */
    private boolean jsonOutput;
    /** Of the current {@link #run}: {@code -q} ({@code --quiet}), no warnings or other notes on standard error. */
    private boolean quiet;

    /** The root help's last lines, after the exit codes; see {@link #epilogue(String)}. */
    private @Nullable String epilogue;

    /** The text {@code -V} prints; null for {@code <name> <version>} of the API. See {@link #version(Supplier)}. */
    private java.util.function.@Nullable Supplier<String> version;

    private record ExtraCommand(String description, @Nullable String synopsis, @Nullable String usageText,
                                @Nullable ExtraCommandHandler handler, boolean takesNoArguments) {
        ExtraCommand withNoArguments() {
            return new ExtraCommand(description, synopsis, usageText, handler, true);
        }
    }

    /**
     * What {@code run} says of an extra command without a handler that it is given; see
     * {@link #extraCommandUnavailable(String)}.
     */
    private String unavailable = "{command} is not available here; run \"{app} {command}\" directly";

    /**
     * Runs an {@link #extraCommand(String, String, ExtraCommandHandler) extra command}: the words after its name, and
     * the runner's output and error streams, so that it writes where the CLI writes (a test's {@code StringWriter}, or
     * {@link StdStreams#protect()}'s real standard output). Returns the exit code. Decided 2026-12-11 (round-12
     * feedback).
     */
    @FunctionalInterface
    public interface ExtraCommandHandler {
        int run(List<String> args, PrintWriter out, PrintWriter err);
    }

    /** The command {@code help <command>}, where the API has no operation or group of that name. */
    static final String HELP = "help";

    /** The command {@code version}, as {@code --version}, where the API has no operation or group of that name. */
    static final String VERSION = "version";
    /** The command {@code schema [<command>]}: the JSON Schema of a command's {@code --json} output. */
    static final String SCHEMA = "schema";

    /** Whether the built-in command {@code name} is there: no operation, group or extra command has its name. */
    private boolean isBuiltIn(String name, java.util.Set<String> apiNames) {
        return !apiNames.contains(name) && !extraCommands.containsKey(name);
    }

    // ── Global flags (spec-cli) ───────────────────────────────────────────────

    /** The global flags as they may be typed before a command: {@code -q}, {@code -y}, {@code --json}. */
    private static boolean isGlobalWord(String word) {
        return word.equals("-q") || word.equals("--quiet") || word.equals("-y") || word.equals("--yes")
                || word.equals("--json") || word.startsWith("--json=");
    }

    /**
     * The command line with the global flags typed before the command moved after it, in their long form: {@code
     * --json -q order get --id 1} is {@code order get --output-json --quiet --id 1} for an operation with a
     * parameter {@code json}, else {@code order get --json --quiet --id 1}. Before a word that names no operation
     * (an unknown command, a group alone, {@code help}, an extra command) they are left out, since they mean nothing
     * there; {@link #jsonOutput} and {@link #quiet} still hold them. Words after {@code --} are never flags.
     */
    private String[] globalsAfterCommand(ApiDefinition def, String[] args) {
        List<String> globals = new ArrayList<>();
        List<String> path = new ArrayList<>();
        List<Operation> ops = def.operations();
        List<OperationGroup> groups = def.groups();
        Operation op = null;
        int i = 0;
        for (; i < args.length; i++) {
            String word = args[i];
            if (word.equals("--")) break;
            if (isGlobalWord(word)) {
                globals.add(word);
                continue;
            }
            if (word.startsWith("-")) break;
            Operation found = ops.stream().filter(o -> o.name().equals(word)).findFirst().orElse(null);
            if (found != null) {
                path.add(word);
                op = found;
                i++;
                break;
            }
            OperationGroup group = groups.stream().filter(g -> g.name().equals(word)).findFirst().orElse(null);
            if (group == null) break;
            path.add(word);
            ops = group.operations();
            groups = group.nested();
        }
        if (globals.isEmpty()) return args;
        List<String> line = new ArrayList<>(path);
        for (String g : globals) {
            if (g.equals("-q") || g.equals("--quiet")) quiet = true;
            else if (g.startsWith("--json")) jsonOutput |= !g.equals("--json=false");
            if (op == null) continue;
            if (g.equals("-q")) line.add("--quiet");
            else if (g.equals("-y")) line.add("--yes");
            else if (g.startsWith("--json")) line.add(jsonOption(def, op) + g.substring("--json".length()));
            else line.add(g);
        }
        line.addAll(List.of(args).subList(i, args.length));
        return line.toArray(String[]::new);
    }

    /**
     * Sets {@link #jsonOutput} and {@link #quiet} from the words after the command, before {@code --}: {@code --json}
     * (or {@code --output-json}, where the operation has a parameter {@code json}), {@code --format json}, {@code -q}
     * where the operation has no {@code -q} of its own, {@code --quiet}.
     */
    private void scanGlobals(ApiDefinition def, String[] args) {
        List<Operation> ops = def.operations();
        List<OperationGroup> groups = def.groups();
        Operation op = null;
        int i = 0;
        for (; i < args.length && op == null; i++) {
            String word = args[i];
            Operation found = ops.stream().filter(o -> o.name().equals(word)).findFirst().orElse(null);
            if (found != null) {
                op = found;
                continue;
            }
            OperationGroup group = groups.stream().filter(g -> g.name().equals(word)).findFirst().orElse(null);
            if (group == null) return;
            ops = group.operations();
            groups = group.nested();
        }
        if (op == null) return;
        String json = jsonOption(def, op);
        String format = formatOption(def, op);
        for (; i < args.length; i++) {
            String word = args[i];
            if (word.equals("--")) break;
            if (word.equals(json) || word.startsWith(json + "=") && !word.equals(json + "=false")) jsonOutput = true;
            if (word.equals(format + "=json") || word.equals(format) && i + 1 < args.length
                    && args[i + 1].equals("json")) jsonOutput = true;
            if (word.equals("--quiet") && !hasParam(def, op, "quiet")
                    || word.equals("-q") && !claimsShort(def, op, "q")) quiet = true;
        }
    }

    private static boolean hasParam(ApiDefinition def, Operation op, String name) {
        return def.paramsOf(op).stream().anyMatch(p -> !(p instanceof PositionalParam) && p.name().equals(name));
    }

    /** Whether a parameter of the operation has this short alias ({@code -q} for {@code --query}). */
    private static boolean claimsShort(ApiDefinition def, Operation op, String letter) {
        return def.paramsOf(op).stream().anyMatch(p -> p instanceof com.calpano.uniapi.model.param.NamedParameter np
                && !(p instanceof PositionalParam) && letter.equals(np.shortAlias()));
    }

    /**
     * {@code -q} ({@code --quiet}) and {@code -y} ({@code --yes}) on a command, and {@code --json} where the command
     * has no result (it writes {@code {}}): each where no parameter of the operation has the name, or the short
     * alias, which stays the operation's. {@code --yes} is shown in the help of a command that changes state, the
     * others are listed once, in the root's help ({@link #listGlobalOptions}).
     *
     * @param flags set by the options: {@code [quiet, yes, json]}
     */
    private static void addGlobalOptions(ApiDefinition def, CommandSpec spec, Operation op, boolean[] flags) {
        if (!hasParam(def, op, "quiet")) {
            OptionSpec.Builder quiet = OptionSpec.builder(claimsShort(def, op, "q")
                    ? new String[]{"--quiet"} : new String[]{"--quiet", "-q"});
            spec.add(quiet.type(Boolean.class).arity("0").hidden(true).description("Only errors on standard error.")
                    .setter(flagSetter(flags, 0)).build());
        }
        if (!hasParam(def, op, "yes")) {
            boolean asks = com.calpano.uniapi.model.Effects.changesState(op);
            OptionSpec.Builder yes = OptionSpec.builder(claimsShort(def, op, "y")
                    ? new String[]{"--yes"} : new String[]{"--yes", "-y"});
            spec.add(yes.type(Boolean.class).arity("0").hidden(!asks)
                    .description("Runs without asking first; " + op.name() + " "
                            + (com.calpano.uniapi.model.Effects.of(op) == com.calpano.uniapi.model.core.Effect.DESTRUCTIVE
                            ? "cannot be undone." : "changes state."))
                    .setter(flagSetter(flags, 1)).build());
        }
        if (op.result() == null && !hasParam(def, op, "json")) {
            spec.add(OptionSpec.builder("--json").type(Boolean.class).arity("0..1").fallbackValue("true")
                    .paramLabel("<bool>").hidden(true).description("Writes {}: " + op.name() + " has no result.")
                    .setter(new ISetter() {
                        @Override public <T> T set(T value) {
                            flags[2] = Boolean.TRUE.equals(value);
                            return null;
                        }
                    }).build());
        }
    }

    /** Sets {@code flags[at]} to the switch's value; picocli also sets the initial value, false, before it parses. */
    private static ISetter flagSetter(boolean[] flags, int at) {
        return new ISetter() {
            @Override public <T> T set(T value) {
                flags[at] = Boolean.TRUE.equals(value);
                return null;
            }
        };
    }

    /** The key of the root help's section {@code Global options:}. */
    private static final String SECTION_KEY_GLOBAL_OPTIONS = "uniapiGlobalOptions";

    /**
     * The root's help lists the flags every command takes, after its own options: {@code -q}, {@code -y} and {@code
     * --json}, and where to find the JSON Schema of the output.
     */
    private void listGlobalOptions(CommandSpec rootSpec, java.util.Set<String> apiNames) {
        String app = executor.definition().name();
        String schema = isBuiltIn(SCHEMA, apiNames) ? " Its JSON Schema: " + app + " schema <command>." : "";
        String text = String.format("%nGlobal options, on every command:%n")
                + "  -q, --quiet     Only errors on standard error.\n"
                + "  -y, --yes       Runs a command that changes state without asking first.\n"
                + wrapIndented("      --json      The result as JSON on standard output, an error as JSON on"
                + " standard error." + schema, 18);
        CommandLine.Model.UsageMessageSpec usage = rootSpec.usageMessage();
        Map<String, CommandLine.IHelpSectionRenderer> sections = new LinkedHashMap<>(usage.sectionMap());
        sections.put(SECTION_KEY_GLOBAL_OPTIONS, help -> text.replace("\n", System.lineSeparator()));
        List<String> keys = new ArrayList<>(usage.sectionKeys());
        int at = keys.indexOf(CommandLine.Model.UsageMessageSpec.SECTION_KEY_OPTION_LIST);
        keys.add(at < 0 ? keys.size() : at + 1, SECTION_KEY_GLOBAL_OPTIONS);
        usage.sectionMap(sections).sectionKeys(keys);
    }

    /** {@code line} wrapped at {@link #HELP_WIDTH}, the lines after the first indented by {@code indent} spaces. */
    private static String wrapIndented(String line, int indent) {
        String lead = line.substring(0, indent);
        String[] lines = wrap(line.substring(indent), HELP_WIDTH - indent).split("\\R");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.length; i++)
            text.append(i == 0 ? lead : " ".repeat(indent)).append(lines[i]).append("\n");
        return text.toString();
    }

    /**
     * {@code version}: the version, as {@code --version}; {@code version --help} its usage. Any other word is {@code
     * BAD_ARGUMENT}, {@code "x": is not expected; version takes no arguments}.
     */
    private int runVersion(ApiDefinition def, List<String> rest, String[] versionLines) {
        if (rest.size() == 1 && isPlainHelp(rest.get(0))) {
            out.println("Usage: " + def.name() + " " + VERSION);
            out.println("Shows the version, as --version does.");
            out.flush();
            return 0;
        }
        if (!rest.isEmpty())
            return usageError(VERSION, ArgumentValidator.showWord(rest.get(0)) + ": is not expected; " + VERSION
                    + " takes no arguments");
        for (String line : versionLines) out.println(line);
        out.flush();
        return 0;
    }

    /**
     * {@code schema <command>}: the JSON Schema of what {@code <command> --json} writes; {@code schema --error} that of
     * the error {@code --json} writes on standard error; {@code schema} alone one document with both for every
     * command, {@code {"commands": {"order get": …}, "error": …, "$defs": …}}, to ship with the tool.
     */
    private int runSchema(ApiDefinition def, List<String> rest) {
        if (rest.size() == 1 && isPlainHelp(rest.get(0))) {
            String app = def.name();
            out.println("Usage: " + app + " " + SCHEMA + " [<command> | --error]");
            out.print(wrap("Shows the JSON Schema of what a command writes with --json; with --error, of the error"
                    + " it writes on standard error with --json; alone, one document with all of them.", HELP_WIDTH));
            out.println();
            out.println("Examples:");
            List<Operation> ops = new ArrayList<>();
            collectOperations(def.operations(), def.groups(), ops);
            if (!ops.isEmpty()) out.println("  " + app + " " + SCHEMA + " " + commandPath(def, ops.get(0)));
            out.println("  " + app + " " + SCHEMA + " > " + app + ".schema.json");
            out.flush();
            return 0;
        }
        Map<String, Object> document;
        if (rest.isEmpty()) {
            Map<String, Object> commands = new LinkedHashMap<>();
            List<Operation> ops = new ArrayList<>();
            collectOperations(def.operations(), def.groups(), ops);
            java.util.Set<String> referenced = new java.util.TreeSet<>();
            for (Operation op : ops) {
                Map<String, Object> schema = outputSchema(def, op, DOCUMENT_SCHEMAS);
                if (schema == null) continue;
                commands.put(commandPath(def, op), schema);
                if (op.result() != null) referenced.addAll(JsonSchemas.referencedTypes(def, op.result().type()));
            }
            document = new LinkedHashMap<>();
            document.put("$schema", "https://json-schema.org/draft/2020-12/schema");
            document.put("title", def.name() + " " + def.version() + ": --json output");
            document.put("commands", commands);
            document.put("error", errorSchema(def));
            if (!referenced.isEmpty()) document.put("$defs", defs(def, referenced, DOCUMENT_SCHEMAS));
        } else if (rest.equals(List.of("--error"))) {
            document = errorSchema(def);
        } else {
            if (isOptionWord(rest.get(0)))
                return usageError(SCHEMA, ArgumentValidator.showWord(rest.get(0)) + ": is not expected; " + SCHEMA
                        + " takes the name of a command, or --error");
            List<Operation> ops = def.operations();
            List<OperationGroup> groups = def.groups();
            Operation op = null;
            int i = 0;
            for (; i < rest.size() && op == null; i++) {
                String word = rest.get(i);
                Operation found = ops.stream().filter(o -> o.name().equals(word)).findFirst().orElse(null);
                if (found != null) {
                    op = found;
                    continue;
                }
                OperationGroup group = groups.stream().filter(g -> g.name().equals(word)).findFirst().orElse(null);
                if (group == null)
                    return fail(executor.resolveError(null, ModelBuilder.error(StandardErrors.UNKNOWN_OPERATION.code(),
                            "Unknown operation \"" + String.join(" ", rest.subList(0, i + 1)) + "\"").build()));
                ops = group.operations();
                groups = group.nested();
            }
            if (op == null)
                return usageError(SCHEMA, String.join(" ", rest) + " is a group; give one of its commands: "
                        + String.join(", ", ops.stream().map(Operation::name).toList()));
            if (i < rest.size())
                return usageError(SCHEMA, ArgumentValidator.showWord(rest.get(i)) + ": is not expected; " + SCHEMA
                        + " takes the name of one command");
            Map<String, Object> schema = outputSchema(def, op, SCHEMAS);
            if (schema == null)
                return fail(executor.resolveError(op, ModelBuilder.error(StandardErrors.BAD_ARGUMENT.code(),
                        commandPath(def, op) + " has no --json output: its result is " + names(op.result().formats())
                                + ", which the operation writes itself").build()));
            document = new LinkedHashMap<>();
            document.put("$schema", "https://json-schema.org/draft/2020-12/schema");
            document.putAll(schema);
            if (op.result() != null) {
                java.util.Set<String> referenced = JsonSchemas.referencedTypes(def, op.result().type());
                if (!referenced.isEmpty()) document.put("$defs", defs(def, referenced, SCHEMAS));
            }
        }
        try {
            writeResult(jsonInOutputCharset(ERROR_JSON.writerWithDefaultPrettyPrinter().writeValueAsString(document)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return fail(def, null, StandardErrors.INTERNAL_ERROR, "Writing the schema failed: " + e.getMessage());
        }
        out.flush();
        return 0;
    }

    /** Schemas of one command, named types under {@code #/$defs/}. */
    private static final JsonSchemas SCHEMAS = new JsonSchemas("#/$defs/");
    /** Schemas of the document of all commands: the same, as its {@code $defs} are at its root too. */
    private static final JsonSchemas DOCUMENT_SCHEMAS = SCHEMAS;

    /**
     * The JSON Schema of what {@code op --json} writes: the result's type; for an operation without a result the
     * empty object it writes; null where the result has no JSON form (a document the operation writes itself in each
     * of its formats, none of them JSON).
     */
    private static @Nullable Map<String, Object> outputSchema(ApiDefinition def, Operation op, JsonSchemas schemas) {
        if (op.result() == null) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("type", "object");
            empty.put("description", op.name() + " has no result: --json writes {}");
            return empty;
        }
        if (!hasJson(op.result())) return null;
        Map<String, Object> schema = new LinkedHashMap<>(schemas.type(def.resolve(op.result().type())));
        String description = def.descriptionOf(op.result().type());
        if (description != null) schema.putIfAbsent("description", description);
        return schema;
    }

    private static Map<String, Object> defs(ApiDefinition def, java.util.Set<String> names, JsonSchemas schemas) {
        Map<String, Object> defs = new LinkedHashMap<>();
        for (String name : names) {
            ParameterType t = def.types().get(name);
            if (t != null) defs.put(name, schemas.type(t));
        }
        return defs;
    }

    /** The schema of an error under {@code --json}: {@code {"error": {code, message, details}}}. */
    private static Map<String, Object> errorSchema(ApiDefinition def) {
        Map<String, Object> inner = new LinkedHashMap<>(new com.calpano.uniapi.io.ErrorResponses(def).errorSchema());
        inner.remove(com.calpano.uniapi.io.ErrorResponses.ERROR_SCHEMA_EXTENSION);
        inner.put("description", "The error: its code, as the help's exit code list names it, and message");
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("description", "What a command given --json writes on standard error when it fails");
        schema.put("required", List.of("error"));
        schema.put("properties", Map.of("error", inner));
        return schema;
    }

    /** The words that run the operation: {@code order get}. */
    private static String commandPath(ApiDefinition def, Operation op) {
        List<String> path = new ArrayList<>();
        if (pathTo(def.operations(), def.groups(), op, path)) return String.join(" ", path);
        return op.name();
    }

    private static boolean pathTo(List<Operation> ops, List<OperationGroup> groups, Operation op, List<String> path) {
        if (ops.contains(op)) {
            path.add(op.name());
            return true;
        }
        for (OperationGroup g : groups) {
            path.add(g.name());
            if (pathTo(g.operations(), g.nested(), op, path)) return true;
            path.remove(path.size() - 1);
        }
        return false;
    }

    /** Whether {@code --json} can write the result: uni-api renders it from its value, or it is declared JSON. */
    private static boolean hasJson(OperationResult result) {
        return cliFormats(result).stream().anyMatch(f -> f.name().equals(Formats.JSON.name()));
    }

    // ── Confirmation (spec-cli) ───────────────────────────────────────────────

    /**
     * Asks before an operation that changes state runs: {@code Do you want to run "order delete" with id "a"? [y/N]} on
     * standard error, the answer a line of standard input; {@code y} or {@code yes} (any case) runs it, anything else,
     * or no answer, is {@code DECLINED}. Where no one can be asked (standard input is no terminal, see {@link
     * #interactive(boolean)}, or the output is {@code --json}) it is {@code CONFIRMATION_REQUIRED}: {@code -y} runs it.
     * Nothing runs either way. Null where it may run.
     */
    private @Nullable Integer confirm(ApiDefinition def, Operation op, Map<String, Object> args) {
        String yes = claimsShort(def, op, "y") || hasParam(def, op, "yes") ? "--yes" : "-y (--yes)";
        String command = commandPath(def, op);
        String what = com.calpano.uniapi.model.Effects.of(op) == com.calpano.uniapi.model.core.Effect.DESTRUCTIVE
                ? "cannot be undone" : "changes state";
        if (jsonOutput || !interactive) {
            String why = jsonOutput ? "the output is JSON" : "standard input is no terminal";
            return fail(def, op, StandardErrors.CONFIRMATION_REQUIRED, command + " " + what + ", and it asks first,"
                    + " but " + why + "; to run it without asking, give " + yes);
        }
        err.print(question(def, op, args) + " [y/N] ");
        err.flush();
        String answer = readLine();
        if (answer != null && (answer.trim().equalsIgnoreCase("y") || answer.trim().equalsIgnoreCase("yes")))
            return null;
        if (answer == null) err.println();
        return fail(def, op, StandardErrors.DECLINED, "Not confirmed; " + command + " did not run");
    }

    /**
     * The question before {@code op} runs: its {@link Operation#confirmation()} with each {@code {name}} the value
     * given, or {@code Do you want to run "order delete" with id "a", force true?}, naming the arguments given (a
     * secret never).
     */
    String question(ApiDefinition def, Operation op, Map<String, Object> args) {
        java.util.Set<String> given = Arguments.given(args);
        Map<String, Parameter> params = new LinkedHashMap<>();
        for (Parameter p : def.paramsOf(op)) params.put(ArgumentValidator.keyOf(p), p);
        if (op.confirmation() != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{([^{}]+)}").matcher(op.confirmation());
            StringBuilder text = new StringBuilder();
            while (m.find()) {
                String name = m.group(1);
                Object value = args.get(name);
                boolean secret = params.get(name) != null && isSecret(def, params.get(name));
                String shown = value == null ? "(none)" : secret ? "***" : value instanceof java.util.Collection<?> c
                        ? String.join(", ", c.stream().map(String::valueOf).toList()) : String.valueOf(value);
                m.appendReplacement(text, java.util.regex.Matcher.quoteReplacement(shown));
            }
            m.appendTail(text);
            return text.toString();
        }
        List<String> named = new ArrayList<>();
        for (Map.Entry<String, Parameter> e : params.entrySet()) {
            Object value = args.get(e.getKey());
            if (value == null || !given.contains(e.getKey()) || isSecret(def, e.getValue())) continue;
            String shown = value instanceof java.util.Collection<?> c
                    ? String.join(", ", c.stream().map(v -> ArgumentValidator.show((Object) v)).toList())
                    : ArgumentValidator.show(value);
            named.add(e.getValue().name() + " " + shown);
        }
        return "Do you want to run \"" + commandPath(def, op) + "\"" + (named.isEmpty() ? ""
                : " with " + String.join(", ", named)) + "?";
    }

    private static boolean isSecret(ApiDefinition def, Parameter p) {
        try {
            ParameterType type = p instanceof ListParam list ? list.itemType()
                    : p instanceof SingleParam single ? single.type()
                    : p instanceof PositionalParam positional ? positional.type() : null;
            return type != null && def.resolve(type) instanceof SecretType;
        } catch (IllegalArgumentException unresolvable) {
            return false;
        }
    }

    /** A line of {@link #in}, read byte by byte so that nothing after it is taken; null at its end. */
    private @Nullable String readLine() {
        java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
        try {
            int b;
            while ((b = in.read()) != -1 && b != '\n') line.write(b);
            if (b == -1 && line.size() == 0) return null;
        } catch (java.io.IOException e) {
            return null;
        }
        return line.toString(java.nio.charset.Charset.defaultCharset()).replace("\r", "");
    }

    /** Writes errors as JSON. */
    private static final com.fasterxml.jackson.databind.ObjectMapper ERROR_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * On {@code System.in}, with {@code out} a terminal where this JVM's standard output is one ({@link
     * StdStreams#terminal()}). For the process's own streams use {@link #forSystem}: here the charsets of {@code out}
     * and {@code err} are unknown ({@link #outputCharset}, {@link #errorCharset}), and whether {@code out} is a terminal
     * is a guess from the JVM's, not from {@code out}.
     */
    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err) {
        this(executor, out, err, System.in);
    }

    /**
     * On {@code in}, with {@code out} a terminal where this JVM's standard output is one ({@link StdStreams#terminal()};
     * {@code System.console() != null} took a redirected output on Java 22 and later for a terminal: round-34
     * feedback). For the process's own streams use {@link #forSystem}: here the charsets of {@code out} and {@code err}
     * are unknown, and whether {@code out} is a terminal is a guess from the JVM's, not from {@code out}.
     */
    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err, InputStream in) {
        this(executor, out, err, in, StdStreams.system().terminal(), null);
    }

    /**
     * @param terminal whether {@code out} is a terminal; decides the default view of a result, see
     *                 {@link #resultFormatFor}
     * @param bytesOut where binary results go, the stream under {@code out}; without it the CLI
     *                 refuses binary results
     */
    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err, InputStream in,
                           boolean terminal, @Nullable OutputStream bytesOut) {
        this.executor = executor;
        this.out = out;
        this.err = err;
        this.in = in;
        this.terminal = terminal;
        this.bytesOut = bytesOut;
        // a person can be asked where the input is this JVM's and it is a terminal; a test's stream is no person
        this.interactive = in == System.in && StdStreams.system().terminal();
    }

    /**
     * Whether a person answers at the input stream, who can be asked before a command that changes state runs. {@link
     * #forSystem} sets it where standard input and output are a terminal; a runner on other streams is not
     * interactive unless set here. Without it such a command needs {@code -y} ({@code --yes}), else it fails with
     * {@code CONFIRMATION_REQUIRED} and nothing runs.
     *
     * @return this runner
     */
    public UniApiCliRunner interactive(boolean interactive) {
        this.interactive = interactive;
        return this;
    }

    /**
     * A runner on standard input, output and error, as a {@code main} method wants it. If
     * {@link StdStreams#protect()} was called, on the real standard output it kept.
     */
    public static UniApiCliRunner forSystem(IExecutor executor) {
        return forSystem(executor, StdStreams.system());
    }

    /** A runner on these streams; see {@link StdStreams#protect()}. */
    public static UniApiCliRunner forSystem(IExecutor executor, StdStreams std) {
        return new UniApiCliRunner(executor, new PrintWriter(std.out(), true), new PrintWriter(std.err(), true),
                std.in(), std.terminal(), std.out()).outputCharset(std.out().charset())
                .errorCharset(std.err().charset()).interactive(std.terminal());
    }

    /**
     * The charset the error stream encodes in ({@link #forSystem} takes it from standard error, US-ASCII under {@code
     * LC_ALL=C}). Each character of an error message it cannot encode is then written as its escape, {@code \\u2013},
     * where the writer made it {@code ?}: {@code "?-path": did you mean --path? (? is an en dash, not a hyphen)} said
     * nothing. A dash hint names such a dash by its code point and name, {@code (U+2013 EN DASH is not a hyphen)}.
     * Nothing changes where the charset encodes everything (UTF-8). Decided 2026-12-12 (round-33 feedback).
     *
     * @return this runner
     */
    public UniApiCliRunner errorCharset(java.nio.charset.@Nullable Charset charset) {
        if (charset != null && errCharset == null && !charset.name().startsWith("UTF-"))
            err = new PrintWriter(new EscapingWriter(err, charset), true);
        this.errCharset = charset;
        return this;
    }

    /**
     * A writer that writes each character its charset cannot encode as {@code \\uXXXX} (each half of a pair as its
     * own escape, as JSON writes them), so that an error message says what it means where the writer under it would
     * write {@code ?}. Decided 2026-12-12 (round-33 feedback).
     */
    static final class EscapingWriter extends java.io.Writer {
        private final java.io.Writer to;
        private final java.nio.charset.CharsetEncoder encoder;
        /** A high surrogate whose low half may come with the next write. */
        private char pending;

        EscapingWriter(java.io.Writer to, java.nio.charset.Charset charset) {
            this.to = to;
            this.encoder = charset.newEncoder();
        }

        @Override public void write(char[] buf, int off, int len) throws java.io.IOException {
            StringBuilder b = new StringBuilder(len + 8);
            for (int i = off; i < off + len; i++) {
                char c = buf[i];
                if (pending != 0) {
                    char high = pending;
                    pending = 0;
                    if (Character.isLowSurrogate(c)) {
                        String pair = new String(new char[]{high, c});
                        if (encoder.canEncode(pair)) b.append(pair);
                        else b.append(escape(high)).append(escape(c));
                        continue;
                    }
                    b.append(escape(high));
                }
                if (Character.isHighSurrogate(c)) pending = c;
                else if (c < 0x80 || !Character.isSurrogate(c) && encoder.canEncode(c)) b.append(c);
                else b.append(escape(c));
            }
            to.write(b.toString());
        }

        private static String escape(char c) {
            return String.format("\\u%04x", (int) c);
        }

        @Override public void flush() throws java.io.IOException {
            if (pending != 0) {
                to.write(escape(pending));
                pending = 0;
            }
            to.flush();
        }

        @Override public void close() throws java.io.IOException {
            flush();
            to.close();
        }
    }

    /**
     * The charset the output stream encodes in ({@link #forSystem} takes it from standard output, which is US-ASCII
     * under {@code LC_ALL=C}, as in cron, {@code env -i} or Docker without {@code LANG}). A JSON result then writes each
     * character the charset cannot encode as its JSON escape, {@code "Gr\\u00f6\\u00dfe"}, which is the same JSON;
     * before, the writer made it {@code ?}, exit 0. In UTF-8 nothing changes but half of a surrogate pair, which no
     * charset encodes, and which goes as its escape, not as {@code ?}. Decided 2026-12-12 (round-31 feedback).
     * NDJSON, and the text view of a result declared {@link com.calpano.uniapi.model.core.TextView#json()}, are JSON
     * too, which scripts parse without {@code --json}, and are escaped the same way; the other text views (tables,
     * fields, strings) are left as they are: they are for a person's terminal, which shows what its locale can.
     * Decided 2026-12-12 (round-32 feedback; round 31 left JSON text views alone). Other text it cannot hold is refused
     * where standard output is no terminal, and written with a warning where it is; a document in its own media type
     * goes as its bytes. Decided 2026-12-12 (round-33 feedback; see {@code writeText}).
     *
     * @return this runner
     */
    public UniApiCliRunner outputCharset(java.nio.charset.@Nullable Charset charset) {
        this.outCharset = charset;
        return this;
    }

    private static boolean isJson(String mediaType) {
        String m = Formats.normalize(mediaType);
        return m.equals("application/json") || m.endsWith("+json");
    }

    /**
     * Whether a text result is JSON, which a JSON escape leaves the same: a JSON format, NDJSON (a JSON value per
     * line), or the text view of a result declared {@link com.calpano.uniapi.model.core.TextView#json()} where
     * uni-api renders it, not a value that presents itself or a string. Decided 2026-12-12 (round-32 feedback).
     */
    private static boolean isJsonText(Operation op, ResultFormat format, @Nullable Object value, String mediaType) {
        if (isJson(mediaType) || Formats.renderingOf(mediaType) == Formats.Rendering.NDJSON) return true;
        if (value instanceof com.calpano.uniapi.executor.Rendered || value instanceof CharSequence
                || value instanceof com.calpano.uniapi.format.TextPresentable || value == null) return false;
        com.calpano.uniapi.model.core.TextView view = op.result() == null ? null : op.result().textView();
        return format.producer() == ResultFormat.Producer.RENDERER
                && Formats.renderingOf(format.mediaType()) == Formats.Rendering.TEXT
                && view != null && view.kind() == com.calpano.uniapi.model.core.TextView.Kind.JSON;
    }

    /** {@code json} with each character {@link #outCharset} cannot encode as its JSON escape. */
    private String jsonInOutputCharset(String json) {
        return ResultRenderer.escapedFor(json, outCharset);
    }

    /**
     * Whether an argument {@code @name} is read from the file {@code name}, as picocli can do ("@-files"). Off by
     * default: an enum value such as {@code @red} would otherwise be replaced by the content of a file {@code red}
     * in the working directory, and {@code @@red} would become {@code @red}, so that the CLI accepted what REST and
     * MCP reject. Turn it on only for an API whose values never start with {@code @}.
     *
     * @return this runner
     */
    public UniApiCliRunner expandAtFiles(boolean expand) {
        this.expandAtFiles = expand;
        return this;
    }

    /**
     * A command the application handles itself, outside the API: {@code serve}, {@code mcp}. It is listed in the
     * root's help with its description, under {@code Other commands:}, and an unknown command is compared with it
     * ({@code xweb srve} → {@code did you mean serve?}). The application runs it before it calls
     * {@link #run(String...)}; should {@code run} get it, that is {@code UNKNOWN_OPERATION}, {@code serve is not
     * available here; run "xweb serve" directly} (round 13, see {@link #extraCommandUnavailable(String)}; was
     * {@code INTERNAL_ERROR}), except for its help: {@code help serve}, {@code serve --help} and {@code serve -h}
     * print {@code Usage: xweb serve} and the description, exit code 0 (round 12); {@code serve -V} the root's
     * version, of every extra command, also one with a handler, which is not called (round 19). {@code -h} or {@code -V}
     * with other words ({@code serve -h 0.0.0.0}) is {@code BAD_ARGUMENT}, also where a handler would take the words,
     * which is not called (round 20, see {@link #helpOrVersionMisuse}). To have {@code run} call it, see
     * {@link #extraCommand(String, String, ExtraCommandHandler)}. An operation or group of the same name wins.
     * Decided 2026-12-11 (round-11 feedback).
     *
     * @return this runner
     */
    public UniApiCliRunner extraCommand(String name, String description) {
        extraCommands.put(name, new ExtraCommand(description, null, null, null, false));
        return this;
    }

    /**
     * {@link #extraCommand(String, String)} with more help: {@code help serve} prints {@code Usage: xweb serve}, the
     * description, an empty line and {@code usageText} as given (its options, environment variables; several lines
     * may be separated by {@code \n}). Decided 2026-12-11 (round-12 feedback): the projects wrote handlers that only
     * printed a usage. A {@code usageText} that starts with {@code Usage:} is the whole help, printed as it is, without
     * the {@code Usage: xweb serve} line and the description, which the root's help lists (round 13); see also
     * {@link #extraCommand(String, String, String, String)} for a synopsis.
     *
     * @return this runner
     */
    public UniApiCliRunner extraCommand(String name, String description, String usageText) {
        extraCommands.put(name, new ExtraCommand(description, null, usageText.isBlank() ? null : usageText, null,
                false));
        return this;
    }

    /**
     * {@link #extraCommand(String, String, String)} with a synopsis of its own, which replaces {@code xweb serve} in
     * the first line of its help: {@code extraCommand("serve", "Starts the web server", "xweb serve [--port <port>]",
     * "Options:\n  --port <port>  The port")} answers {@code help serve} with {@code Usage: xweb serve [--port
     * <port>]}, the description, an empty line and the text. A synopsis that starts with {@code Usage:} is printed
     * as it is. Decided 2026-12-11 (round-13 feedback).
     *
     * @param synopsis   null or blank for {@code <app> <name>}
     * @param usageText  null or blank for none; one that starts with {@code Usage:} is the whole help, see
     *                   {@link #extraCommand(String, String, String)}
     * @return this runner
     */
    public UniApiCliRunner extraCommand(String name, String description, @Nullable String synopsis,
                                        @Nullable String usageText) {
        extraCommands.put(name, new ExtraCommand(description, synopsis == null || synopsis.isBlank() ? null : synopsis,
                usageText == null || usageText.isBlank() ? null : usageText, null, false));
        return this;
    }

    /**
     * {@link #extraCommand(String, String)} that {@link #run(String...)} runs: {@code run("serve", "--port", "8080")}
     * returns {@code handler.applyAsInt(List.of("--port", "8080"))}, {@code help serve} passes {@code --help}.
     *
     * @return this runner
     */
    public UniApiCliRunner extraCommand(String name, String description,
                                        java.util.function.ToIntFunction<List<String>> handler) {
        return extraCommand(name, description, (args, o, e) -> handler.applyAsInt(args));
    }

    /**
     * {@link #extraCommand(String, String, java.util.function.ToIntFunction)} whose handler gets the runner's output
     * and error streams besides the words: {@code (args, out, err) -> serve(args, out)}. Both are flushed after it
     * returns. Decided 2026-12-11 (round-12 feedback).
     *
     * @return this runner
     */
    public UniApiCliRunner extraCommand(String name, String description, ExtraCommandHandler handler) {
        extraCommands.put(name, new ExtraCommand(description, null, null, handler, false));
        return this;
    }

    /**
     * Marks {@link #extraCommand extra commands} that take no words after their name: {@code run("mcp", "foo")} is
     * {@code Error [BAD_ARGUMENT]: "foo": is not expected; mcp takes no arguments}, the {@code Try 'xweb mcp --help'}
     * line and {@code BAD_ARGUMENT}'s resolved exit code, before a handler is called; {@code --help} and {@code -h}
     * still print its help, {@code -V} and {@code --version} the root's version (round 19). Call it after
     * {@code extraCommand}. Decided 2026-12-11 (round-13 feedback).
     *
     * @return this runner
     * @throws IllegalArgumentException where a name is no extra command
     */
    public UniApiCliRunner takesNoArguments(String... names) {
        for (String name : names) {
            ExtraCommand extra = extraCommands.get(name);
            if (extra == null) throw new IllegalArgumentException(name + " is no extra command; add it first");
            extraCommands.put(name, extra.withNoArguments());
        }
        return this;
    }

    /**
     * What {@link #run(String...)} says of an extra command without a handler that it is given, as the message of
     * {@code UNKNOWN_OPERATION} (exit code 2 unless the API declares another): by default {@code serve is not
     * available here; run "xweb serve" directly}, for a runner that serves a command line where the application's
     * own commands do not run (a daemon's {@code /cli}). {@code {command}} and {@code {app}} are replaced by the
     * command's and the API's name. Decided 2026-12-11 (round-13 feedback): it was {@code INTERNAL_ERROR}, exit
     * code 1, {@code "serve" is a command the application runs itself, and it did not}, which read like a bug.
     *
     * @return this runner
     */
    public UniApiCliRunner extraCommandUnavailable(String message) {
        this.unavailable = message;
        return this;
    }

    /**
     * Reports a usage error of an {@link #extraCommand(String, String, ExtraCommandHandler) extra command} as the CLI
     * reports its own: {@code Error [BAD_ARGUMENT]: <message>} and {@code Try '<app> <command> --help' for more
     * information.} on the error stream, and returns {@code BAD_ARGUMENT}'s exit code as the API resolves it (2
     * unless declared otherwise), for the handler to return: {@code return runner.usageError("serve", "--port: must
     * be a number, got \"x\"");}. Decided 2026-12-11 (round-13 feedback).
     *
     * @return the exit code
     */
    public int usageError(@Nullable String command, String message) {
        ApiDefinition def = executor.definition();
        int exit = fail(executor.resolveError(null, ModelBuilder.error(StandardErrors.BAD_ARGUMENT.code(), message)
                .build()));
        // null: the root's, Try 'xweb --help' (round-14 feedback)
        tryLine("Try '" + def.name() + (command == null ? "" : " " + command) + " --help' for more information.");
        return exit;
    }

    /**
     * {@link #usageError(String, String)} for a word the handler does not know, worded as the CLI words its own and
     * compared with {@code knownOptions}: an option, {@code --prot: is not a parameter of serve; did you mean --port?
     * the options are --port, --host}; another word, {@code "port": is not expected; did you mean --port?}. Decided
     * 2026-12-11 (round-14 feedback).
     * <p>
     * Since round 21 this form does not know which of the options are switches, so {@code --write=true} for a known
     * {@code --write} is {@code the form --write=<value> is not taken}, without telling how to give it: round 15's
     * {@code give the value as a word of its own: --write true} failed again where {@code --write} is a switch. Give
     * the switches with {@link #usageError(String, String, java.util.Collection, java.util.Collection)} to have it
     * told. Decided 2026-12-12 (round-21 feedback).
     * <p>
     * A known option without {@code =}, {@code --port}, is {@code --port: is given more than once; give it once}; a
     * {@code --} is {@code "--": is not expected}, with {@code serve takes no positional arguments} only where the
     * command is marked {@link #takesNoArguments}. Decided 2026-12-12 (round-22 feedback).
     *
     * @param command      null for the root
     * @param knownOptions the options of the command, with their dashes
     * @return the exit code
     */
    public int usageError(@Nullable String command, String word, java.util.Collection<String> knownOptions) {
        return usageError(command, word, knownOptions, null);
    }

    /**
     * {@link #usageError(String, String, java.util.Collection)} for a command whose switches are known: of {@code
     * knownOptions}, those in {@code switches} take no value, the others one. {@code --port=8080}, where the handler
     * takes {@code --port 8080} only, is {@code give the value as a word of its own: --port 8080}; {@code --write=true}
     * for the switch {@code --write} is {@code --write takes no value: --write} ({@code --write=false}: {@code leave it
     * out}). Decided 2026-12-12 (round-21 feedback): kbt's {@code serve --write=true} was told {@code --write true},
     * which failed again. A yes or a no that the command line has once, right after one of {@code switches}, is {@code
     * "yes": is not expected; --write is a switch; give --write} ({@code leave it out} for a no). Decided 2026-12-12
     * (round-23 feedback).
     *
     * @param command      null for the root
     * @param knownOptions the options of the command, with their dashes, switches included
     * @param switches     the options of {@code knownOptions} that take no value, with their dashes
     * @return the exit code
     */
    public int usageError(@Nullable String command, String word, java.util.Collection<String> knownOptions,
                          java.util.@Nullable Collection<String> switches) {
        return usageError(command, word, knownOptions, switches, lastArgs);
    }

    /**
     * {@link #usageError(String, String, java.util.Collection, java.util.Collection)} with the words of the command
     * line given, for a handler that runs before {@link #run(String...)} or without it (kbt's {@code serve} and
     * {@code mcp}, read in {@code main}): the yes-or-no rule needs the words, which the four-argument form takes from
     * the last {@code run}. {@code serve --write yes} is {@code "yes": is not expected; --write is a switch; give
     * --write} only where {@code words} has the {@code yes} once, right after {@code --write}. Decided 2026-12-12
     * (round-24 feedback).
     *
     * @param words the words of the command line, the command's name and the words before it allowed
     * @return the exit code
     */
    public int usageError(@Nullable String command, String word, java.util.Collection<String> knownOptions,
                          java.util.@Nullable Collection<String> switches, List<String> words) {
        String name = command == null ? executor.definition().name() : command;
        // serve --, where the handler takes no "--": a word, not an option (round-21 feedback); "takes no positional
        // arguments" only where the runner knows it, takesNoArguments (round-22 feedback)
        ExtraCommand extra = command == null ? null : extraCommands.get(command);
        String noPositionals = extra != null && extra.takesNoArguments() ? "; " + name
                + " takes no positional arguments" : "";
        if (word.equals("--")) return usageError(command, "\"--\": is not expected" + noPositionals);
        // –-write, —port: a typographic dash where exactly one of the options is meant, as the CLI's own options are
        // told (decided 2026-12-12, round-33 feedback; it was "is not expected", or a did-you-mean without the dash)
        Map<String, Object> dashOptions = new LinkedHashMap<>();
        for (String o : knownOptions) dashOptions.put(o, o);
        String[] dash = dashHint(word, dashOptions, o -> switches != null && !switches.contains(o), errCharset);
        if (dash != null)
            return usageError(command, ArgumentValidator.showWord(word) + ": did you mean " + dash[0] + "? ("
                    + dash[1] + ")");
        if (isOptionWord(word)) {
            String bare = word.contains("=") ? word.substring(0, word.indexOf('=')) : word;
            // --port, known: the handler had it already (round-22 feedback; it was "is not a parameter of serve")
            if (bare.equals(word) && knownOptions.contains(word))
                return usageError(command, word + ": is given more than once; give it once");
            // --port=8080 where the handler knows --port but not that form (round-15 feedback); only where it is known
            // whether --port takes a value: --write=true was told --write true, which a switch refuses (round 21)
            if (!bare.equals(word) && knownOptions.contains(bare)) {
                String value = word.substring(bare.length() + 1);
                String form = word + ": the form " + bare + "=<value> is not taken";
                if (switches == null) return usageError(command, form);
                if (switches.contains(bare)) {
                    String lower = value.toLowerCase(java.util.Locale.ROOT);
                    boolean no = lower.equals("false") || NO_WORDS.contains(lower);
                    boolean yes = lower.equals("true") || isYesOrNo(lower) && !no;
                    return usageError(command, word + ": " + bare + " takes no value" + (yes ? ": " + bare
                            : no ? "; leave it out" : ""));
                }
                return usageError(command, form + "; give the value as a word of its own: " + bare + " "
                        + shellWord(value));
            }
            // never the word typed: serve --port, where the handler found no value (round-20 feedback)
            List<String> similar = new ArrayList<>(Suggestions.similar(bare, knownOptions));
            similar.remove(bare);
            // --help and --version only where they would be all that is typed (round-27 feedback)
            if (similar.isEmpty() && helpWouldWork(word, tailAfter(words, command)))
                similar = new ArrayList<>(Suggestions.similar(bare, HELP_OPTIONS));
            similar.remove(bare);
            return usageError(command, bare + ": " + ArgumentValidator.unknownMessage(name, bare,
                    List.copyOf(knownOptions), "options", true, similar));
        }
        // serve --write yes, where --write is a switch: how to give it, only where the runner's command line has the
        // word once, right after the switch (round-23 feedback)
        if (switches != null && isYesOrNo(word)) {
            int at = words.indexOf(word);
            if (at > 0 && at == words.lastIndexOf(word) && switches.contains(words.get(at - 1))) {
                String sw = words.get(at - 1);
                String form = switchForm(sw, word, false);
                // the handler takes no --write=false (round 21): a no is "leave it out"
                return usageError(command, ArgumentValidator.showWord(word) + ": is not expected; " + sw
                        + " is a switch; " + (form.startsWith("give " + sw + "=false") ? "leave it out" : form));
            }
        }
        List<String> similar = new ArrayList<>(Suggestions.similar(word, knownOptions));
        similar.remove(word);
        return usageError(command, ArgumentValidator.showWord(word) + ": is not expected"
                + (similar.isEmpty() ? "" : "; did you mean " + String.join(", ", similar) + "?"));
    }

    /**
     * Lines at the end of the root's help, after the exit codes: the environment variables the application reads,
     * where its documentation is. Printed as given, after an empty line, not wrapped, indentation kept; several lines
     * separated by {@code \n}. Decided 2026-12-11 (round-12 feedback); round 13: picocli wrapped it at about 80
     * columns.
     *
     * @return this runner
     */
    public UniApiCliRunner epilogue(@Nullable String text) {
        this.epilogue = text == null || text.isBlank() ? null : text;
        return this;
    }

    /**
     * What {@code -V} and {@code --version} print, on the root, every group and command and every
     * {@link #extraCommand extra command}: by default the API's name and version, {@code xweb 1.2}. The supplier is
     * asked once per {@link #run(String...)}; several lines may be separated by {@code \n}. Decided 2026-12-12
     * (round-19 feedback): an application that prints its build or the uni-api version besides had no way to.
     *
     * @param version null for the default
     * @return this runner
     */
    public UniApiCliRunner version(java.util.function.@Nullable Supplier<String> version) {
        this.version = version;
        return this;
    }

    /** The lines {@code -V} prints: {@link #version(java.util.function.Supplier)}'s, else the API's name and version. */
    private String[] versionLines(ApiDefinition def) {
        String text = version == null ? null : version.get();
        if (text == null) text = def.name() + " " + def.version();
        return text.split("\\R", -1);
    }

    public int run(String... args) {
        ApiDefinition def = executor.definition();
        java.util.Set<String> apiNames = new java.util.HashSet<>();
        def.operations().forEach(o -> apiNames.add(o.name()));
        def.groups().forEach(g -> apiNames.add(g.name()));
        String[] versionLines = versionLines(def);
        jsonOutput = false;
        quiet = false;
        // tool --json get, tool -q group get: a global flag before the command is the command's (spec-cli)
        args = globalsAfterCommand(def, args);
        scanGlobals(def, args);
        // -h -h, --help --help, -h --: help asked for once (round-21 feedback)
        args = onceHelp(List.of(args)).toArray(String[]::new);
        lastArgs = List.of(args);
        // -h <command> on the root or a group is help <command> (round-20 feedback)
        args = helpBeforeCommand(def, apiNames, args);
        // help -h <command>, help --help <command>: help <command> (round-21 feedback); help -h alone is the root's
        args = helpDashHCommand(apiNames, List.of(args)).toArray(String[]::new);
        // help <command> is <command> --help: help nosuch is UNKNOWN_OPERATION, as nosuch --help is (round-11)
        if (args.length >= 1 && args[0].equals(HELP) && !apiNames.contains(HELP) && !extraCommands.containsKey(HELP)) {
            // help set -V, help search -hq: -h and -V take no other words, and help is one (rounds 19 and 20)
            Integer misuse = helpWordsAfterHelp(def, apiNames, List.of(args).subList(1, args.length));
            if (misuse != null) return misuse;
            Integer surplus = wordsAfterHelpCommand(def, apiNames, args);
            if (surplus != null) return surplus;
            args = helpCommand(args);
        }
        if (args.length >= 1 && extraCommands.containsKey(args[0]) && !apiNames.contains(args[0]))
            return runExtra(def, args[0], List.of(args).subList(1, args.length), versionLines);
        if (args.length >= 1 && isBuiltIn(VERSION, apiNames) && args[0].equals(VERSION))
            return runVersion(def, List.of(args).subList(1, args.length), versionLines);
        if (args.length >= 1 && isBuiltIn(SCHEMA, apiNames) && args[0].equals(SCHEMA))
            return runSchema(def, List.of(args).subList(1, args.length));
        CommandSpec rootSpec = CommandSpec.create();
        rootSpec.name(def.name()).mixinStandardHelpOptions(true);
        rootSpec.version(versionLines);
        if (def.description() != null) rootSpec.usageMessage().description(def.description());
        listGlobalOptions(rootSpec, apiNames);
        if (epilogue != null) rawFooter(rootSpec, epilogue);

        Map<CommandSpec, Command> commands = new HashMap<>();
        List<String> argv = List.of(args);
        addOperationsToSpec(def, rootSpec, def.operations(), commands, argv, versionLines);
        addGroupsToSpec(def, rootSpec, def.groups(), commands, argv, versionLines);
        addExtraCommands(rootSpec, apiNames, args, versionLines);
        listExitCodes(rootSpec, rootErrors(def));

        CommandLine cl = new CommandLine(rootSpec);
        // after the subcommands are added, so that it holds for each: @red is a value, not a file to read
        cl.setExpandAtFiles(expandAtFiles);
        // a word that looks like an option is never taken as the value of the one before it: --status --limt 1 is
        // "--status needs a value" and "--limt is unknown", not the status "--limt" (round-7 feedback)
        cl.setUnmatchedOptionsAllowedAsOptionParameters(false);
        cl.setOut(out);
        cl.setErr(err);
        cl.setParameterExceptionHandler((ex, ignored) -> usageError(def, ex, commands));

        if (args.length == 1 && "--generate-completion".equals(args[0])) {
            out.println(AutoComplete.bash(def.name(), cl));
            out.flush();
            return 0;
        }

        // no command at all: the root's help, as an error (round-12 feedback)
        if (args.length == 0) return missingCommand(rootSpec);
        Integer unknown = unknownCommandBeforeHelp(rootSpec, args);
        if (unknown != null) return unknown;
        Integer clash = helpOptionClash(def, rootSpec, commands, args);
        if (clash != null) return clash;
        Integer help = helpWins(def, rootSpec, commands, args);
        if (help != null) return help;
        return cl.execute(args);
    }

    /**
     * {@code help -h <command>} and {@code help --help <command>} as {@code help <command>}, the help word left out;
     * the words as they are otherwise ({@code help -h} alone is the root's help), and where the API or an extra command
     * has a command named {@code help}. The same in {@link #run} and {@link #helpOrVersionMisuse}. Decided 2026-12-12
     * (round-21 feedback; round 22 applied it in {@code helpOrVersionMisuse} too, which refused {@code help -h layout}).
     */
    private List<String> helpDashHCommand(java.util.Set<String> apiNames, List<String> args) {
        if (args.size() > 2 && args.get(0).equals(HELP) && isPlainHelp(args.get(1)) && !isOptionWord(args.get(2))
                && !args.get(2).equals("--") && !apiNames.contains(HELP) && !extraCommands.containsKey(HELP)) {
            List<String> line = new ArrayList<>(args);
            line.remove(1);
            return line;
        }
        return args;
    }

    /** The command line of the last {@link #run}, after {@link #onceHelp}: what an error of the root looks at. */
    private List<String> lastArgs = List.of();

    /**
     * The words with help asked for once: a plain {@code -h} or {@code --help} right after another is left out, and
     * so is a {@code --} that ends the line right after one ({@code -h -h}, {@code --help --help}, {@code -h --} were
     * {@code -h shows help and takes no other words}). Decided 2026-12-12 (round-21 feedback).
     */
    static List<String> onceHelp(List<String> words) {
        List<String> once = new ArrayList<>();
        for (String w : words) {
            if (once.contains("--")) {
                once.add(w);
                continue;
            }
            boolean prevHelp = !once.isEmpty() && isPlainHelp(once.get(once.size() - 1));
            if (prevHelp && isPlainHelp(w)) continue;
            once.add(w);
        }
        int n = once.size();
        if (n >= 2 && once.get(n - 1).equals("--") && isPlainHelp(once.get(n - 2))
                && once.indexOf("--") == n - 1) once.remove(n - 1);
        return once;
    }

    private static boolean isPlainHelp(String word) {
        return word.equals("-h") || word.equals("--help");
    }

    /**
     * Help, where a plain {@code -h} or {@code --help} that {@link #helpOrVersionWithWords} lets pass is on an
     * operation's command line: printed before picocli parses, so that it wins over whatever else is wrong on the
     * line, consistently. picocli printed help for {@code findFiles --limit=abc -h} and {@code --bogus -h}, but
     * {@code must be true or false} for {@code --wait=no -h}, since it converts a switch's value while it parses.
     * Decided 2026-12-12 (round-21 feedback): help wins for a trailing {@code -h} (or one before an option); the
     * misuses {@link #helpOrVersionWithWords} refuses are refused before. Null where help is not asked for.
     */
    private @Nullable Integer helpWins(ApiDefinition def, CommandSpec root, Map<CommandSpec, Command> commands,
                                       String[] args) {
        CommandSpec spec = root;
        int i = 0;
        while (i < args.length && !args[i].startsWith("-")) {
            CommandLine sub = spec.subcommands().get(args[i]);
            if (sub == null) return null;
            spec = sub.getCommandSpec();
            i++;
        }
        Command command = commands.get(spec);
        if (command == null) return null;
        List<String> words = List.of(args).subList(i, args.length);
        int dashes = words.indexOf("--");
        List<String> options = dashes < 0 ? words : words.subList(0, dashes);
        java.util.Set<String> valueOptions = valueOptions(def, command.op());
        boolean asked = false;
        for (int at = 0; at < options.size(); at++) {
            if (at > 0 && valueOptions.contains(options.get(at - 1))) continue;
            asked |= isPlainHelp(options.get(at));
        }
        if (!asked) return null;
        spec.commandLine().usage(out);
        out.flush();
        return 0;
    }

    /**
     * {@code BAD_ARGUMENT} for words after the command that {@code help} is asked for: {@code help serve x} printed the
     * help of serve and exited 0, the {@code x} passed over; now it is {@code "x": is not expected; help takes the name
     * of a command only: xweb help serve}, as {@code help nosuch} is an error too. Null where there are none, where the
     * words name no command (that is {@code help nosuch}'s error), or where the first word is an option ({@code help
     * --hlp}, the root's error). Decided 2026-12-12 (round-17 feedback). Options are words too since round 20: {@code
     * help search -q x} printed the help of search, exit 0; it is {@code "-q": is not expected; help takes the name of a
     * command only: kbt help search}; {@code -h} and {@code --help} are passed over ({@code help search -h} is help).
     */
    private @Nullable Integer wordsAfterHelpCommand(ApiDefinition def, java.util.Set<String> apiNames, String[] args) {
        List<String> rest = new ArrayList<>(List.of(args).subList(1, args.length));
        rest.removeIf(a -> a.equals("-h") || a.equals("--help"));
        if (!rest.isEmpty() && isOptionWord(rest.get(0))) return null;
        List<Operation> operations = def.operations();
        List<OperationGroup> groups = def.groups();
        for (int i = 0; i < rest.size(); i++) {
            String word = rest.get(i);
            boolean leaf = i == 0 && extraCommands.containsKey(word) && !apiNames.contains(word)
                    || operations.stream().anyMatch(o -> o.name().equals(word));
            boolean surplus = isOptionWord(word);
            if (leaf || surplus) {
                int last = surplus ? i - 1 : i;
                if (last + 1 == rest.size()) return null;
                String command = String.join(" ", rest.subList(0, last + 1));
                return usageError(command, ArgumentValidator.showWord(rest.get(last + 1)) + ": is not expected; "
                        + HELP + " takes the name of a command only: " + def.name() + " " + HELP + " " + command);
            }
            OperationGroup group = groups.stream().filter(g -> g.name().equals(word)).findFirst().orElse(null);
            if (group == null) return null;
            operations = group.operations();
            groups = group.nested();
        }
        return null;
    }

    /**
     * The words of {@code help …} as the command line they stand for: {@code help greet} is {@code greet --help}.
     * Where they ask for help themselves ({@code help --help}, {@code help -h}, {@code help greet -h}), as they are, so
     * that picocli is not given {@code --help} twice, which it refuses; where they start with an option that is not
     * a help option ({@code help --hlp}), as they are too, so that it is reported as at the root ({@code did you mean
     * --help?}) instead of the root's help. Decided 2026-12-11 (round-12 feedback).
     */
    private static String[] helpCommand(String[] args) {
        List<String> rest = List.of(args).subList(1, args.length);
        boolean asksHelp = rest.stream().anyMatch(a -> a.equals("--help") || a.equals("-h"));
        boolean unknownOption = !rest.isEmpty() && isOptionWord(rest.get(0)) && !isHelpOption(rest.get(0));
        if (asksHelp || unknownOption) return rest.toArray(String[]::new);
        String[] withHelp = rest.toArray(new String[rest.size() + 1]);
        withHelp[rest.size()] = "--help";
        return withHelp;
    }

    /**
     * {@code Error [BAD_ARGUMENT]: Missing command} and the help of the root or group, on standard error, for a
     * command line that names no command where one must be named: {@code xweb} alone, {@code xweb registered}. Exit
     * code {@code BAD_ARGUMENT}'s (2). Decided 2026-12-11 (round-12 feedback): was picocli's {@code Missing required
     * subcommand} and a {@code Try} line; a person who types the application's name alone wants to see its commands,
     * and a script must not take that for success.
     */
    private int missingCommand(CommandSpec spec) {
        boolean root = spec.parent() == null;
        int exit = fail(executor.resolveError(null, ModelBuilder.error(StandardErrors.BAD_ARGUMENT.code(),
                root ? "Missing command" : "Missing command of " + spec.name()).build()));
        if (jsonOutput) return exit;
        err.println();
        spec.commandLine().usage(err);
        err.flush();
        return exit;
    }

    /**
     * Runs an {@link #extraCommand}: its handler; without one its usage where help is asked for, and
     * {@code INTERNAL_ERROR} otherwise, since the application runs it itself.
     */
    private int runExtra(ApiDefinition def, String name, List<String> rest, String[] versionLines) {
        ExtraCommand extra = extraCommands.get(name);
        // serve -h 0.0.0.0, mcp -h x, serve --port 1 -V: BAD_ARGUMENT, before a handler is called, which got them and
        // printed its help, exit 0 (round-20 feedback; round 19 checked -V only, and only without a handler)
        Integer misuse = helpOrVersionWithWords(def, List.of(name), null, false, rest);
        if (misuse != null) return misuse;
        int dashesAt = rest.indexOf("--");
        List<String> options = dashesAt < 0 ? rest : rest.subList(0, dashesAt);
        boolean asksHelp = options.stream().anyMatch(a -> a.equals("--help") || a.equals("-h"));
        // serve -V: the root's version, as serve -h is its usage; mcp -V was "is not expected", serve -V (no handler)
        // "run cardui serve directly", which starts a server (round-19 feedback)
        if (rest.size() == 1 && (rest.get(0).equals("-V") || rest.get(0).equals("--version"))) {
            for (String line : versionLines) out.println(line);
            out.flush();
            return 0;
        }
        if (extra.takesNoArguments() && !asksHelp && !rest.isEmpty())
            return usageError(name, ArgumentValidator.showWord(rest.get(0)) + ": is not expected; " + name
                    + " takes no arguments");
        if (extra.handler() != null) {
            try {
                return extra.handler().run(rest, out, err);
            } finally {
                out.flush();
                err.flush();
            }
        }
        if (asksHelp) {
            String usage = extra.usageText();
            if (usage != null && usage.startsWith("Usage:")) {
                // the application's own help, whole: the description is the root's listing's
                out.print(usage.endsWith("\n") ? usage : usage + "\n");
                out.flush();
                return 0;
            }
            String synopsis = extra.synopsis() == null ? def.name() + " " + name : extra.synopsis();
            out.println(synopsis.startsWith("Usage:") ? synopsis : "Usage: " + synopsis);
            // wrapped as the root's listing wraps it (round-14 feedback)
            if (!extra.description().isBlank()) out.print(wrap(extra.description(), HELP_WIDTH));
            if (usage != null) {
                out.println();
                out.print(usage.endsWith("\n") ? usage : usage + "\n");
            }
            out.flush();
            return 0;
        }
        return fail(executor.resolveError(null, ModelBuilder.error(StandardErrors.UNKNOWN_OPERATION.code(),
                unavailable.replace("{command}", name).replace("{app}", def.name())).build()));
    }

    /** The width picocli wraps help at, which an extra command's help keeps to. */
    static final int HELP_WIDTH = 80;

    /** Text wrapped at word boundaries to lines of at most {@code width} characters, each ended by a line break. */
    static String wrap(String text, int width) {
        StringBuilder out = new StringBuilder();
        for (String paragraph : text.split("\\R", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.trim().split("\\s+")) {
                if (word.isEmpty()) continue;
                if (!line.isEmpty() && line.length() + 1 + word.length() > width) {
                    out.append(line).append(System.lineSeparator());
                    line.setLength(0);
                }
                line.append(line.isEmpty() ? "" : " ").append(word);
            }
            out.append(line).append(System.lineSeparator());
        }
        return out.toString();
    }

    /** The key of the root help's section that ends it, the {@link #epilogue(String)}. */
    private static final String SECTION_KEY_EPILOGUE = "uniapiEpilogue";

    /**
     * The epilogue as given, after the exit codes and an empty line: picocli's footer wraps its lines at the width of
     * the help (about 80 columns), losing their indentation. Decided 2026-12-11 (round-13 feedback).
     */
    private static void rawFooter(CommandSpec spec, String text) {
        CommandLine.Model.UsageMessageSpec usage = spec.usageMessage();
        Map<String, CommandLine.IHelpSectionRenderer> sections = new LinkedHashMap<>(usage.sectionMap());
        String shown = System.lineSeparator() + text.replace("\r\n", "\n").replace("\n", System.lineSeparator())
                + (text.endsWith("\n") ? "" : System.lineSeparator());
        sections.put(SECTION_KEY_EPILOGUE, help -> shown);
        List<String> keys = new ArrayList<>(usage.sectionKeys());
        int at = keys.indexOf(CommandLine.Model.UsageMessageSpec.SECTION_KEY_FOOTER);
        keys.add(at < 0 ? keys.size() : at + 1, SECTION_KEY_EPILOGUE);
        usage.sectionMap(sections).sectionKeys(keys);
    }

    /**
     * The {@link #extraCommand}s and {@code help}, as commands of the root's help and as names an unknown command is
     * compared with; {@code run} dispatches them before picocli parses, so that their own options are theirs.
     */
    private void addExtraCommands(CommandSpec rootSpec, java.util.Set<String> apiNames, String[] args,
                                  String[] versionLines) {
        java.util.Set<String> others = new java.util.LinkedHashSet<>();
        Map<String, String> listed = new LinkedHashMap<>();
        extraCommands.forEach((name, extra) -> listed.put(name, extra.description()));
        listed.putIfAbsent(HELP, "Shows the help of a command: help <command>");
        listed.putIfAbsent(VERSION, "Shows the version, as --version does");
        listed.putIfAbsent(SCHEMA, "Shows the JSON Schema of a command's --json output: schema <command>");
        listed.forEach((name, description) -> {
            if (apiNames.contains(name)) return;
            Callable<Integer> call = () -> {
                // reached through picocli only where options come first (-V serve): the words after the name
                int at = List.of(args).indexOf(name);
                List<String> rest = at < 0 ? List.of() : List.of(args).subList(at + 1, args.length);
                if (name.equals(HELP) && !extraCommands.containsKey(HELP)) {
                    rootSpec.commandLine().usage(out);
                    out.flush();
                    return 0;
                }
                if (name.equals(VERSION) && !extraCommands.containsKey(VERSION))
                    return runVersion(executor.definition(), rest, versionLines);
                if (name.equals(SCHEMA) && !extraCommands.containsKey(SCHEMA))
                    return runSchema(executor.definition(), rest);
                return runExtra(executor.definition(), name, rest, versionLines);
            };
            CommandSpec stub = CommandSpec.wrapWithoutInspection(call);
            stub.name(name);
            stub.usageMessage().description(description);
            stub.parser().unmatchedArgumentsAllowed(true);
            rootSpec.addSubcommand(name, new CommandLine(stub));
            others.add(name);
        });
        listOtherCommands(rootSpec, others);
    }

    /** The key of the root help's section {@code Other commands:}. */
    private static final String SECTION_KEY_OTHER_COMMANDS = "uniapiOtherCommands";

    /**
     * The root's help lists the API's commands under {@code Commands:} and the {@link #extraCommand}s and {@code help}
     * after them, under {@code Other commands:}, so that a reader tells what the API does from what the application
     * adds. Decided 2026-12-11 (round-12 feedback): they were one list, {@code help} in the middle of the API's.
     */
    private static void listOtherCommands(CommandSpec rootSpec, java.util.Set<String> others) {
        if (others.isEmpty()) return;
        CommandLine.Model.UsageMessageSpec usage = rootSpec.usageMessage();
        Map<String, CommandLine.IHelpSectionRenderer> sections = new LinkedHashMap<>(usage.sectionMap());
        java.util.function.Function<CommandLine.Help, Map<String, CommandLine.Help>> api = help -> {
            Map<String, CommandLine.Help> m = new LinkedHashMap<>(help.subcommands());
            m.keySet().removeAll(others);
            return m;
        };
        sections.put(CommandLine.Model.UsageMessageSpec.SECTION_KEY_COMMAND_LIST_HEADING,
                help -> api.apply(help).isEmpty() ? "" : help.commandListHeading());
        sections.put(CommandLine.Model.UsageMessageSpec.SECTION_KEY_COMMAND_LIST,
                help -> help.commandList(api.apply(help)));
        sections.put(SECTION_KEY_OTHER_COMMANDS, help -> {
            Map<String, CommandLine.Help> m = new LinkedHashMap<>(help.subcommands());
            m.keySet().retainAll(others);
            if (m.isEmpty()) return "";
            return String.format("Other commands:%n") + help.commandList(m);
        });
        List<String> keys = new ArrayList<>(usage.sectionKeys());
        int at = keys.indexOf(CommandLine.Model.UsageMessageSpec.SECTION_KEY_COMMAND_LIST);
        keys.add(at < 0 ? keys.size() : at + 1, SECTION_KEY_OTHER_COMMANDS);
        usage.sectionMap(sections).sectionKeys(keys);
    }

    /**
     * The operation of a command, the arguments picocli has set for it, the {@code --format} it was given (or null),
     * and the command line, which orders the violations.
     */
    /**
     * A command of the operation {@code op}, as picocli fills it.
     *
     * @param noItem the value of each list option that splits and was given a value with no item, {@code --prio=,}
     *               ({@link SplitItems#hasNoItem}), by the option's parameter name
     * @param arrayText the values of each list option as typed, in order ({@link #arrayText}), by the option's
     *                  parameter name: those that are, or hold, the JSON text of an array are refused
     */
    private record Command(Operation op, Map<String, Object> args, String[] formatName, List<String> argv,
                           Map<String, String> noItem, Map<String, List<String>> arrayText) {
        Command(Operation op, Map<String, Object> args, String[] formatName, List<String> argv) {
            this(op, args, formatName, argv, new LinkedHashMap<>(), new LinkedHashMap<>());
        }
    }

    private void addOperationsToSpec(ApiDefinition def, CommandSpec parentSpec, List<Operation> operations,
                                     Map<CommandSpec, Command> commands, List<String> argv, String[] versionLines) {
        for (Operation op : operations) {
            CommandSpec subSpec = buildSubcommand(def, op, commands, argv, versionLines);
            parentSpec.addSubcommand(op.name(), new CommandLine(subSpec));
        }
    }

    private void addGroupsToSpec(ApiDefinition def, CommandSpec parentSpec, List<OperationGroup> groups,
                                 Map<CommandSpec, Command> commands, List<String> argv, String[] versionLines) {
        for (OperationGroup group : groups) {
            CommandSpec groupSpec = CommandSpec.create();
            groupSpec.name(group.name()).mixinStandardHelpOptions(true);
            groupSpec.version(versionLines);
            if (group.description() != null) groupSpec.usageMessage().description(group.description());
            addOperationsToSpec(def, groupSpec, group.operations(), commands, argv, versionLines);
            addGroupsToSpec(def, groupSpec, group.nested(), commands, argv, versionLines);
            parentSpec.addSubcommand(group.name(), new CommandLine(groupSpec));
        }
    }

    /**
     * The arguments as the executor gets them ({@link Arguments#prepare}), checked as text; null after it
     * has reported the violations, with the arguments picocli could not match ({@code unmatched}) and a
     * {@code --format} that is none of the result's among them, so that one does not hide another. They are
     * listed in the order of the command line, the missing required ones last ({@link #inCommandLineOrder}).
     */
    private @Nullable Map<String, Object> checked(ApiDefinition def, Command command, List<String> unmatched,
                                                  CommandSpec spec, int[] exit) {
        return checked(def, command, unmatched, spec, exit, List.of(), false);
    }

    /**
     * {@link #checked(ApiDefinition, Command, List, CommandSpec, int[])} with violations picocli's parse found
     * ({@code extra}); {@code interrupted} where picocli stopped before the end of the command line, so that an option
     * it did not reach is not reported as missing when it is there.
     */
    private @Nullable Map<String, Object> checked(ApiDefinition def, Command command, List<String> unmatched,
                                                  CommandSpec spec, int[] exit, List<Violation> extra,
                                                  boolean interrupted) {
        Operation op = command.op();
        Validation mode = executor.validation();
        // Every argument came as text; a flag left out is false, not missing
        Map<String, Object> args = Arguments.prepare(def, op, TextArguments.of(command.args()), mode, key -> true);
        List<Violation> violations = new ArrayList<>(ArgumentValidator.check(def, op, args, mode, key -> true));
        // --prio=, or --prio ", ": no item, refused as such, where picocli made it an empty list that did nothing
        // (decided 2026-12-12, round-24 feedback); what else the empty list would be told is not said besides
        if (mode != Validation.OFF) {
            for (Map.Entry<String, String> e : command.noItem().entrySet()) {
                violations.removeIf(v -> v.parameter().equals(e.getKey()));
                violations.add(new Violation(e.getKey(), e.getKey(), "type", SplitItems.noItemMessage(e.getValue(),
                        false)));
            }
            atFiles(def, op, command.args(), violations);
            arrayTextViolations(def, op, command.arrayText(), violations, mode);
            notText(def, op, command.args(), violations);
        }
        if (interrupted) violations.removeIf(v -> v.rule().equals("required") && onCommandLine(def, op, v, command.argv()));
        violations.addAll(extra);
        violations.addAll(unmatchedViolations(def, op, unmatched, violations, command.argv(), spec.name(), mode, errCharset,
                command.args()));
        Violation format = formatViolation(def, op, command.formatName(), command.argv());
        if (format != null) violations.add(format);
        if (violations.isEmpty()) return args;
        violations = inCommandLineOrder(def, op, violations, command.args(), command.argv(), spec.name());
        ArgumentErrors argumentErrors = new ArgumentErrors(violations, v -> cliName(def, op, v));
        exit[0] = fail(executor.resolveError(op, argumentErrors), argumentErrors);
        tryHelp(spec);
        return null;
    }

    /**
     * A value that holds U+FFFD, the replacement character: the JVM decodes the command line before uni-api sees it,
     * and makes each byte that is no character in its encoding U+FFFD, so that {@code bcard set -v $'J\xf6rg'} (Latin-1
     * typed in a UTF-8 terminal, or any non-ASCII under {@code LC_ALL=C}) wrote {@code J\\uFFFDrg}, exit 0. Refused, as
     * REST and MCP refuse such a body since round 29. What the validator says of that parameter besides is not said.
     * Decided 2026-12-12 (round-31 feedback).
     *
     * <p>Decided 2026-12-12 (round-32 feedback): U+FFFD in valid UTF-8 (a file named {@code rep\uFFFDlace.txt} that an
     * operation lists) is indistinguishable here from bytes the JVM replaced, and is refused too; the message no longer
     * claims the command line held bytes that are not UTF-8, but says what is known: {@code --path: holds U+FFFD (at
     * character 4), which is what the command line becomes where its bytes are not UTF-8; check the terminal's
     * encoding (LANG, LC_ALL), or send this value over REST or MCP if U+FFFD is really part of it}. A parameter that
     * takes JSON text (an object, an array, any value) is told that the escape {@code \\ufffd} in its JSON text passes
     * too. {@link Validation#OFF} lets it through.
     */
    private static void notText(ApiDefinition def, Operation op, Map<String, Object> args, List<Violation> violations) {
        for (Map.Entry<String, Object> e : args.entrySet()) {
            Object value = e.getValue();
            List<?> values = value instanceof List<?> l ? l : java.util.Collections.singletonList(value);
            for (int i = 0; i < values.size(); i++) {
                if (!(values.get(i) instanceof String s)) continue;
                int at = s.indexOf('\uFFFD');
                if (at < 0) continue;
                String key = e.getKey();
                Parameter p = def.paramsOf(op).stream().filter(q -> ArgumentValidator.keyOf(q).equals(key))
                        .findFirst().orElse(null);
                ParameterType type = p == null ? null : resolvedOrNull(def, valueType(p));
                boolean jsonText = type instanceof ObjectType || type instanceof ArrayType || type instanceof AnyType;
                violations.removeIf(v -> v.parameter().equals(key));
                violations.add(new Violation(key, key, "unicode", "holds U+FFFD (at character " + (at + 1)
                        + "), which is what the command line becomes where its bytes are not " + commandLineEncoding()
                        + "; check the terminal's encoding (LANG, LC_ALL), or "
                        + (jsonText ? "write it as the escape \\ufffd in the JSON text, or " : "")
                        + "send this value over REST or MCP if U+FFFD is really part of it"));
                break;
            }
        }
    }

    /** The encoding the JVM decoded the command line in: {@code UTF-8}, {@code US-ASCII} under {@code LC_ALL=C}. */
    private static String commandLineEncoding() {
        String name = System.getProperty("sun.jnu.encoding");
        if (name == null || name.isBlank()) return "text in its encoding";
        try {
            return java.nio.charset.Charset.forName(name).name();
        } catch (RuntimeException unknown) {
            return name;
        }
    }

    /**
     * A list option of scalar items given the JSON text of one array, {@code --items '["a.txt","docs"]'}, is refused:
     * {@code --items: is the JSON text of an array; give each item as its own --items (--items a.txt --items docs)},
     * for a list that splits {@code …, or separate them with commas (--ids a.txt,docs)}. The example only where every
     * element is a scalar the item type takes, and, for the separated form, none holds the separator; else none.
     * What the validator says of that parameter besides is not said. adir's {@code historyForget -r T -i
     * '["a.txt"]'} exited 0 and forgot nothing (the one item was the text itself), {@code itemTypes -i
     * '["a.txt","docs"]'} looked up {@code ["a.txt"} and {@code "docs"]}. Round 26 left the CLI unchanged, as its
     * values are text; agents that read the array schema of REST or MCP use the CLI, and type the array. Decided
     * 2026-12-12 (round-27 feedback). A list whose items are arrays, objects or of any type takes the text as before.
     *
     * <p>Decided 2026-12-12 (round-28 feedback): for a list that splits, a part that is the JSON text of an array is
     * refused the same, {@code -i '["a.txt"],["docs"]'} (it exited 0); the example names every item of every value of
     * the option ({@code -i b -i '["a.txt"]'}: {@code --items b --items a.txt}); with one item in all, the separated
     * form, the same example again, is not offered. Text near JSON ({@code '[a.txt]'}, {@code "['a.txt']"}) is an
     * item as before.
     */
    private static void arrayTextViolations(ApiDefinition def, Operation op, Map<String, List<String>> arrayText,
                                            List<Violation> violations, Validation mode) {
        for (Map.Entry<String, List<String>> e : arrayText.entrySet()) {
            ListParam list = def.paramsOf(op).stream().filter(p -> p instanceof ListParam && p.name().equals(e.getKey()))
                    .map(p -> (ListParam) p).findFirst().orElse(null);
            if (list == null) continue;
            ParameterType item = resolvedOrNull(def, list.itemType());
            if (!(item instanceof StringType || item instanceof IntegerType || item instanceof NumberType
                    || item instanceof BooleanType || item instanceof SecretType)) continue;
            boolean splits = list.split() != null && !list.split().isEmpty();
            if (e.getValue().stream().noneMatch(v -> JsonText.isOneArray(v) || splits && arrayParts(v, list.split())))
                continue;
            String key = ArgumentValidator.keyOf(list);
            boolean secret = item instanceof SecretType;
            String option = "--" + list.name();
            String message = "is the JSON text of an array; give each item as its own " + option;
            List<String> values = secret ? null : arrayItems(def, list, e.getValue(), mode);
            // an item with the separator, or space around it, would be split or trimmed: no example
            if (values != null && splits && values.stream().anyMatch(v -> v.contains(list.split())
                    || !v.equals(v.strip()))) values = null;
            if (values != null) {
                StringBuilder b = new StringBuilder();
                for (String v : values) b.append(b.isEmpty() ? "" : " ").append(option).append(' ').append(shellWord(v));
                message += " (" + b + ")";
            }
            // one item: "or separate them with commas" would repeat the example (round-28 feedback)
            if (splits && (values == null || values.size() > 1)) {
                message += ", or separate them with " + separatorWords(list.split());
                if (values != null) message += " (" + option + " " + shellWord(String.join(list.split(), values)) + ")";
            }
            violations.removeIf(v -> v.parameter().equals(key));
            violations.add(new Violation(key, key, "type", message));
        }
    }

    /**
     * Whether a value of a list that splits at {@code separator} holds the JSON text of an array: a part
     * ({@code ["a.txt"],["docs"]}), or JSON values separated by it of which one is an array ({@code
     * ["a","b"],["c","d"]}). Decided 2026-12-12 (round-28 feedback).
     */
    private static boolean arrayParts(String value, String separator) {
        for (String part : SplitItems.of(value, separator)) if (JsonText.isOneArray(part)) return true;
        return commaJsonValues(value, separator).stream().anyMatch(v -> v instanceof List);
    }

    /** {@code value} read as JSON values separated by {@code ","} ({@code ["a"],["b"]}); empty where it is not. */
    private static List<?> commaJsonValues(String value, String separator) {
        if (!",".equals(separator) || !value.strip().startsWith("[")) return List.of();
        try {
            return JsonText.STRICT.readValue("[" + value + "]", List.class);
        } catch (Exception notJson) {
            return List.of();
        }
    }

    /**
     * The items {@code typed}, the values of a list option, stand for, as the words to give: an array's JSON text its
     * elements, a value of a list that splits its parts (each an array's elements where it is one), any other value
     * itself. Null where an array is empty, or any element is no scalar, or any word is not one the list's item type
     * takes, so that the example given works.
     */
    private static @Nullable List<String> arrayItems(ApiDefinition def, ListParam list, List<String> typed,
                                                     Validation mode) {
        boolean splits = list.split() != null && !list.split().isEmpty();
        List<String> words = new ArrayList<>();
        for (String value : typed) {
            List<String> got;
            if (JsonText.isOneArray(value)) got = arrayItems(def, list, value, mode);
            else if (splits) {
                got = new ArrayList<>();
                List<?> values = commaJsonValues(value, list.split());
                // ["a","b"],["c"]: the values' elements; "a","b" is two items with their quotes, as the CLI splits it
                if (values.stream().anyMatch(v -> v instanceof List)) {
                    for (Object v : values) {
                        List<String> w = elementWords(def, list, v instanceof List<?> l ? l : List.of(v), mode);
                        if (w == null) return null;
                        got.addAll(w);
                    }
                } else {
                    for (String part : SplitItems.of(value, list.split())) {
                        List<String> w = JsonText.isOneArray(part) ? arrayItems(def, list, part, mode)
                                : elementWords(def, list, List.of(part), mode);
                        if (w == null) return null;
                        got.addAll(w);
                    }
                }
            } else got = elementWords(def, list, List.of(value), mode);
            if (got == null) return null;
            words.addAll(got);
        }
        return words.isEmpty() ? null : words;
    }

    /**
     * The elements of {@code json}, one array, as the words to give: null where it is empty, or where any element is
     * no scalar or not one the list's item type takes, so that the example given works.
     */
    private static @Nullable List<String> arrayItems(ApiDefinition def, ListParam list, String json, Validation mode) {
        List<?> elements;
        try {
            elements = JsonText.STRICT.readValue(json.strip(), List.class);
        } catch (Exception notOne) {
            return null;
        }
        return elementWords(def, list, elements, mode);
    }

    /** {@link #arrayItems(ApiDefinition, ListParam, String, Validation)} of the elements read. */
    private static @Nullable List<String> elementWords(ApiDefinition def, ListParam list, List<?> elements,
                                                       Validation mode) {
        if (elements.isEmpty()) return null;
        List<String> words = new ArrayList<>();
        for (Object element : elements) {
            if (!(element instanceof String || element instanceof Number || element instanceof Boolean)) return null;
            String word = element instanceof String s ? s : Arguments.textOf(element);
            // --items -x would need --items=-x, and an empty item is no word to show: no example
            if (word.isEmpty() || word.startsWith("-") || !itemFits(def, list, word, mode)) return null;
            words.add(word);
        }
        return words;
    }

    /**
     * An object or array option given {@code @file} is told {@code ; @-files are not read}, where they are not
     * ({@link #expandAtFiles(boolean)}): {@code --filter: must be an object, got "@filter.json"; @-files are not read}.
     * Decided 2026-12-12 (round-24 feedback).
     */
    private void atFiles(ApiDefinition def, Operation op, Map<String, Object> args, List<Violation> violations) {
        if (expandAtFiles) return;
        for (int k = 0; k < violations.size(); k++) {
            Violation v = violations.get(k);
            if (!v.rule().equals("type") || !v.path().equals(v.parameter())
                    || !(args.get(v.parameter()) instanceof String text) || !text.startsWith("@") || text.length() < 2)
                continue;
            Parameter p = def.paramsOf(op).stream().filter(q -> ArgumentValidator.keyOf(q).equals(v.parameter()))
                    .findFirst().orElse(null);
            if (p == null || !(resolvedOrNull(def, valueType(p)) instanceof ObjectType || resolvedOrNull(def,
                    valueType(p)) instanceof ArrayType)) continue;
            violations.set(k, new Violation(v.parameter(), v.path(), v.rule(), v.message() + "; @-files are not read",
                    v.parameters()));
        }
    }

    /**
     * {@code --format: must be one of json, text; got "jsn"; did you mean json?} where the format asked for is none
     * of the command's, in the words of an enum violation; null where it is one, or none was asked for.
     */
    private static @Nullable Violation formatViolation(ApiDefinition def, Operation op, String[] asked,
                                                       List<String> argv) {
        String formatName = asked[0];
        if (formatName == null || op.result() == null) return null;
        List<ResultFormat> formats = cliFormats(op.result());
        String option = formatOption(def, op);
        // --json --format text, in either order, printed JSON without a word (round-16 feedback)
        if (asked[1] != null && asked[2] != null) {
            var chosen = cliFormat(asked[1], formats);
            // as typed: --output-json where the operation has a parameter json (round-17 feedback)
            String json = jsonOption(def, op);
            if (chosen.isPresent() && !chosen.get().name().equals("json"))
                return new Violation(json, json, "conflict", "asks for JSON and " + option + " for "
                        + chosen.get().name() + "; give one of them");
            if (chosen.isPresent()) return null;
            formatName = asked[1];
        }
        if (cliFormat(formatName, formats).isPresent()) return null;
        // --format=-text: no "did you mean text?", --text may be meant as well; --format=-json is told --json, where
        // that is the runner's and not given, which gives JSON whichever was meant (round-21 feedback)
        if (formatName.startsWith("-")) {
            List<String> names = formats.stream().map(ResultFormat::name).toList();
            String message = "must be one of " + String.join(", ", names) + "; got "
                    + ArgumentValidator.show(formatName);
            String json = jsonOption(def, op);
            if (formatName.equals("-json") && json.equals("--json") && names.contains("json") && asked[2] == null
                    && argv.stream().noneMatch(t -> t.equals(json) || t.startsWith(json + "=")))
                message += "; did you mean --json?";
            return new Violation(option, option, "enum", message);
        }
        return new Violation(option, option, "enum", com.calpano.uniapi.validation.Enums.oneOf(
                formats.stream().map(ResultFormat::name).toList(), formatName));
    }

    /**
     * The violations in the order of the command line: each where its option (or positional value, or unknown
     * argument) first appears after the command's name; one whose place is not found after those; a missing
     * required argument, which has no place, last. Ties keep the validator's order, which is the parameters'.
     * Decided 2026-12-11 (round-6 feedback).
     */
    static List<Violation> inCommandLineOrder(ApiDefinition def, Operation op, List<Violation> violations,
                                              Map<String, Object> given, List<String> argv, String command) {
        int from = argv.indexOf(command) + 1;
        List<String> tokens = argv.subList(Math.max(0, Math.min(from, argv.size())), argv.size());
        Map<Violation, Integer> position = new java.util.IdentityHashMap<>();
        for (Violation v : violations) position.put(v, position(def, op, v, given, tokens));
        List<Violation> sorted = new ArrayList<>(violations);
        sorted.sort(java.util.Comparator.comparingInt(position::get));
        return sorted;
    }

    private static int position(ApiDefinition def, Operation op, Violation v, Map<String, Object> given,
                                List<String> tokens) {
        String key = v.parameter();
        if (v.rule().equals("required") && v.path().equals(key) && !given.containsKey(key)) return Integer.MAX_VALUE;
        List<String> names = new ArrayList<>();
        String value = null;
        for (Parameter p : def.paramsOf(op)) {
            if (!ArgumentValidator.keyOf(p).equals(key)) continue;
            if (p instanceof PositionalParam) {
                Object v0 = given.get(key);
                if (v0 instanceof List<?> l && !l.isEmpty()) v0 = l.get(0);
                value = v0 == null ? null : String.valueOf(v0);
            } else {
                names.add("--" + p.name());
                if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && np.shortAlias() != null)
                    names.add("-" + np.shortAlias());
            }
        }
        boolean quoted = false;
        if (names.isEmpty() && value == null) {
            if (key.startsWith("-")) names.add(key);
            // a surplus word, quoted as its violation shows it, also where it is shortened (round-9 feedback)
            else if (key.startsWith("\"")) quoted = true;
        }
        Map<String, Parameter> byName = quoted ? byName(def, op) : Map.of();
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (value != null && t.equals(value)) return i;
            // not where the word is an option's value: -k text -v some more text, "text" is the last (round 22)
            if (quoted && ArgumentValidator.showWord(t).equals(key) && !(i > 0
                    && byName.get(tokens.get(i - 1)) != null && !isSwitch(def, byName.get(tokens.get(i - 1)))))
                return i;
            for (String n : names)
                if (t.equals(n) || t.startsWith(n + "=")
                        || !n.startsWith("--") && t.startsWith(n) && !t.startsWith("--")) return i;
        }
        return Integer.MAX_VALUE - 1;
    }

    /** An unknown one-letter option's suggestion: as shown ({@code -n (--limit)}), and the option it names. */
    private record Initial(String shown, String option) {}

    /**
     * For a one-letter option that is unknown ({@code -c}), the option it can only mean; null where that is not
     * certain. Decided 2026-12-12 (round-17 feedback): backstart-mock's {@code token -t maps -c mighty-maps},
     * {@code --client} meant. Decided 2026-12-12 (round-18 feedback), so that the option told is provably the one meant:
     * <ul>
     *   <li>the other case of a short alias of the operation, where it is not given and takes the value:
     *       {@code findFiles -N 5} → {@code -n (--limit)}, {@code setColor -C red} → {@code -c (--color)}; where the
     *       other case is an alias here but not that option's, nothing; nothing either where another option of the
     *       operation whose name starts with the letter, in any case, is not given and takes the value (kbt's
     *       {@code set … -P /data/x} is not {@code -p (--path)}, as {@code --pointer} takes it too; decided
     *       2026-12-12, round-26 feedback);</li>
     *   <li>else the one option whose name starts with the letter, in any case, among the operation's and the runner's,
     *       counted only where it is not given and takes the value: a bare {@code -x} (no value after it) only a switch,
     *       {@code -x v} only an option whose type takes {@code v} ({@code setLayout -L grid} → {@code --layout}, with
     *       {@code --limit} given); never a switch that is on by default ({@code view -d} was {@code --dotFolders});</li>
     *   <li>nothing where another operation of the API has the letter as the short alias of an option of another name:
     *       {@code -d} is {@code --deep} or {@code --depth} elsewhere in xweb, so {@code view -d} is no hint. For the
     *       other case of a short alias, such an alias in the other case than typed counts only where this operation
     *       has its option too: adir's {@code findFiles -N 5} is {@code -n (--limit)}, though {@code -n} is {@code
     *       --note} elsewhere (decided 2026-12-12, round-27 feedback).</li>
     * </ul>
     * Decided 2026-12-12 (round-19 feedback): a yes or a no ({@code -f yes}) counts the switches too, so that
     * shannon's {@code send_message … -f yes} is no hint ({@code --from_name} and {@code --force}; it was
     * {@code --from_name}); a bare {@code -x} where a switch with that letter is given is no hint (kbt's {@code set …
     * -d --dryRun=false} was {@code --delete}); a list that splits takes a value item by item ({@code -s done,open} →
     * {@code --status}); another operation's alias counts in either case; a one-letter option's name is shown as
     * {@code -q (--q)}. A one-letter unknown option gets no similar-name suggestion besides.
     */
    private static @Nullable Initial byInitial(ApiDefinition def, Operation op, String name, @Nullable String value,
                                               List<String> argv) {
        if (!name.matches("-[A-Za-z0-9]")) return null;
        String letter = name.substring(1);
        // kbt set … -d --dryRun=false: a bare -d beside a switch of that letter given is no hint; it was --delete
        // (round-19 feedback)
        if (value == null)
            for (Parameter p : def.paramsOf(op))
                if (isSwitch(def, p) && given(def, op, p, argv) && (p.name().regionMatches(true, 0, letter, 0, 1)
                        || p instanceof com.calpano.uniapi.model.param.NamedParameter np
                        && letter.equalsIgnoreCase(np.shortAlias()))) return null;
        String other = letter.equals(letter.toLowerCase(java.util.Locale.ROOT))
                ? letter.toUpperCase(java.util.Locale.ROOT) : letter.toLowerCase(java.util.Locale.ROOT);
        if (!other.equals(letter)) {
            for (Parameter p : def.paramsOf(op)) {
                if (p instanceof PositionalParam || !(p instanceof com.calpano.uniapi.model.param.NamedParameter np)
                        || !other.equals(np.shortAlias())) continue;
                // another operation's alias of the letter counts only where the option it names is this
                // operation's too: adir's findFiles -N 5 is -n (--limit), -n being --note elsewhere, which findFiles
                // has not (decided 2026-12-12, round-27 feedback)
                if (given(def, op, p, argv) || !takes(def, p, value)
                        || aliasElsewhere(def, op, letter, p.name(), true)) return null;
                // kbt's set … -P /data/x was -p (--path), where --pointer, required and not given, takes the value
                // as well: another option of the letter that is not given and takes the value is no hint (decided
                // 2026-12-12, round-26 feedback)
                for (Parameter q : def.paramsOf(op))
                    if (q != p && !(q instanceof PositionalParam) && !q.name().isEmpty()
                            && q.name().regionMatches(true, 0, letter, 0, 1)
                            && !given(def, op, q, argv) && takes(def, q, value)) return null;
                return new Initial("-" + other + " (--" + p.name() + ")", "--" + p.name());
            }
        }
        char initial = Character.toLowerCase(letter.charAt(0));
        List<String> candidates = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) {
            if (p instanceof PositionalParam || p.name().isEmpty()
                    || Character.toLowerCase(p.name().charAt(0)) != initial) continue;
            if (!given(def, op, p, argv) && takes(def, p, value))
                // a one-letter option's name as the other case's: -q (--q) (round-19 feedback)
                candidates.add(p.name().length() == 1 && p instanceof com.calpano.uniapi.model.param.NamedParameter np
                        && np.shortAlias() != null ? "-" + np.shortAlias() + " (--" + p.name() + ")" : "--" + p.name());
        }
        for (String r : runnerOptions(def, op)) {
            String bare = r.replaceFirst("^-+", "");
            if (def.paramsOf(op).stream().anyMatch(p -> p.name().equals(bare))) continue;
            if (Character.toLowerCase(bare.charAt(0)) != initial) continue;
            if (argv.stream().anyMatch(t -> t.equals(r) || t.startsWith(r + "="))) continue;
            boolean isJson = r.equals(jsonOption(def, op));
            if (isJson ? value == null : value != null && isFormatName(def, op, value)) candidates.add(r);
        }
        if (candidates.size() != 1) return null;
        String shown = candidates.get(0);
        String option = shown.contains("(") ? shown.substring(shown.indexOf('(') + 1, shown.length() - 1) : shown;
        if (aliasElsewhere(def, op, letter, option.substring(2))) return null;
        return new Initial(shown, option);
    }

    /**
     * For an unknown option such as {@code --p}, two dashes before a letter that is the short alias of an option of the
     * operation: {@code -p (--path)}, where that option is not given and takes the value after it; null otherwise.
     * Decided 2026-12-12 (round-23 feedback): adir's {@code listDir --p T} was told {@code the only option is --path}
     * and {@code --path: is required}.
     */
    private static @Nullable Initial doubleDashAlias(ApiDefinition def, Operation op, String name,
                                                     @Nullable String value, List<String> argv) {
        if (!name.matches("--[A-Za-z0-9]")) return null;
        String letter = name.substring(2);
        for (Parameter p : def.paramsOf(op)) {
            if (p instanceof PositionalParam || !(p instanceof com.calpano.uniapi.model.param.NamedParameter np)
                    || !letter.equals(np.shortAlias())) continue;
            if (given(def, op, p, argv) || !takes(def, p, value)) return null;
            return new Initial("-" + letter + " (--" + p.name() + ")", "--" + p.name());
        }
        return null;
    }

    /**
     * For an unknown option that is an option and its value in one word, {@code "--status open"} (quoted as one): the
     * two as words of their own, {@code --status open}, where the option is the operation's, not given, and takes the
     * rest; null otherwise. Decided 2026-12-12 (round-23 feedback).
     */
    private static @Nullable Initial separateWords(ApiDefinition def, Operation op, String token, List<String> argv) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(-{1,2}[^\\s=]+)\\s+(\\S.*)", java.util.regex.Pattern.DOTALL)
                .matcher(token);
        if (!m.matches()) return null;
        Parameter p = byName(def, op).get(m.group(1));
        List<String> others = argv.stream().filter(t -> !t.equals(token)).toList();
        if (p == null || given(def, op, p, others)) return null;
        String rest = m.group(2).strip();
        if (isSwitch(def, p) || !takes(def, p, rest)) return null;
        return new Initial(m.group(1) + " " + shellWord(rest), "--" + p.name());
    }

    /**
     * For an unknown option such as {@code --h2}, an option's name with a number joined to it: {@code --h 2}, where that
     * option is the only one so spelt, is not given, and takes the number; null otherwise. Decided 2026-12-12
     * (round-21 feedback; xweb's {@code place … --h2} was told nothing but {@code --h: is required}).
     */
    private static @Nullable Initial numberJoined(ApiDefinition def, Operation op, String name, List<String> argv) {
        if (!name.startsWith("--") || name.length() < 4) return null;
        List<Initial> found = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) {
            if (p instanceof PositionalParam || isSwitch(def, p)) continue;
            String option = "--" + p.name();
            if (!name.startsWith(option) || name.length() == option.length()) continue;
            String number = name.substring(option.length());
            if (!isNumber(number) || !Character.isDigit(number.charAt(number.length() - 1))) continue;
            if (given(def, op, p, argv) || !takes(def, p, number)) return null;
            found.add(new Initial(option + " " + number, option));
        }
        return found.size() == 1 ? found.get(0) : null;
    }

    /**
     * Whether {@code -v} is the one word after a command, group or the root ({@code words}) and no option of the API
     * is {@code v} by name or short alias, in any operation: then {@code -V (--version)} is meant, and following it
     * prints the version. Decided 2026-12-12 (round-21 feedback).
     */
    private static boolean versionMeant(ApiDefinition def, String name, List<String> words) {
        if (!name.equals("-v") || !words.equals(List.of("-v"))) return false;
        for (Operation o : allOperations(def))
            for (Parameter p : def.paramsOf(o))
                if (!(p instanceof PositionalParam) && (p.name().equals("v")
                        || p instanceof com.calpano.uniapi.model.param.NamedParameter np && "v".equals(np.shortAlias())))
                    return false;
        for (Parameter p : def.params())
            if (p.name().equals("v")
                    || p instanceof com.calpano.uniapi.model.param.NamedParameter np && "v".equals(np.shortAlias()))
                return false;
        return true;
    }

    /**
     * The value of an unknown option: after its {@code =}, else the word right after it on the command line where that
     * is no option; null for none ({@code view -r T -d}).
     */
    private static @Nullable String valueAfter(String token, List<String> argv, String command) {
        if (token.contains("=")) return token.substring(token.indexOf('=') + 1);
        int from = Math.max(0, Math.min(argv.indexOf(command) + 1, argv.size()));
        List<String> tokens = argv.subList(from, argv.size());
        int at = tokens.indexOf(token);
        if (at < 0 || at + 1 >= tokens.size()) return null;
        String next = tokens.get(at + 1);
        return isOptionWord(next) || next.equals("--") ? null : next;
    }

    /**
     * Whether an option takes the value after an unknown option for it: a switch none, or a yes or a no ({@code true},
     * {@code false}, and the words {@link #YES_NO} a switch is told about: {@code -f yes} may be {@code --force},
     * round-19 feedback), unless it is on by default, which nobody types; another option a value its type takes, a
     * list that splits each of the items ({@code -s done,open} → {@code --status}, round 19).
     */
    private static boolean takes(ApiDefinition def, Parameter p, @Nullable String value) {
        if (isSwitch(def, p)) {
            Object dflt = Arguments.defaultOf(def, p);
            if (dflt instanceof Boolean b ? b : dflt != null && "true".equalsIgnoreCase(dflt.toString())) return false;
            return value == null || isYesOrNo(value);
        }
        if (value != null && p instanceof ListParam list && list.split() != null && !list.split().isEmpty()
                && value.contains(list.split())) {
            List<String> items = SplitItems.of(value, list.split());
            for (String item : items)
                if (!itemFits(def, list, item, Validation.LENIENT)) return false;
            return !items.isEmpty();
        }
        return value != null && fitsWord(def, p, value, Validation.LENIENT);
    }

    /** {@code true}, {@code false}, or one of {@link #YES_NO}, in any case. */
    private static boolean isYesOrNo(String word) {
        String lower = word.toLowerCase(java.util.Locale.ROOT);
        return lower.equals("true") || lower.equals("false") || YES_NO.contains(lower);
    }

    /**
     * Whether an operation of the API other than {@code op} has {@code -letter}, in either case, for an option not named
     * {@code name}. Decided 2026-12-12 (round-19 feedback): in either case, as the one-letter rule compares names in
     * either case; the safer choice, since it gives fewer hints (round 18 compared the case).
     */
    private static boolean aliasElsewhere(ApiDefinition def, Operation op, String letter, String name) {
        return aliasElsewhere(def, op, letter, name, false);
    }

    /**
     * {@link #aliasElsewhere(ApiDefinition, Operation, String, String)}; with {@code onlyHere}, an alias in the other
     * case than typed counts only where {@code op} has its option too (one in the case typed always counts): for the
     * other case of a short alias, where the option the other operation names cannot be meant in this one. Decided
     * 2026-12-12 (round-27 feedback).
     */
    private static boolean aliasElsewhere(ApiDefinition def, Operation op, String letter, String name,
                                          boolean onlyHere) {
        for (Operation o : allOperations(def)) {
            if (o == op) continue;
            for (Parameter p : def.paramsOf(o))
                if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && !(p instanceof PositionalParam)
                        && letter.equalsIgnoreCase(np.shortAlias()) && !p.name().equals(name)
                        && (!onlyHere || letter.equals(np.shortAlias())
                        || def.paramsOf(op).stream().anyMatch(q -> q.name().equals(p.name()))))
                    return true;
        }
        return false;
    }

    /** The API's operations, those in groups too. */
    private static List<Operation> allOperations(ApiDefinition def) {
        List<Operation> all = new ArrayList<>(def.operations());
        java.util.ArrayDeque<OperationGroup> groups = new java.util.ArrayDeque<>(def.groups());
        while (!groups.isEmpty()) {
            OperationGroup g = groups.pop();
            all.addAll(g.operations());
            groups.addAll(g.nested());
        }
        return all;
    }

    /** Whether the option or positional of a violation is on the command line, after the command's name. */
    private static boolean onCommandLine(ApiDefinition def, Operation op, Violation v, List<String> argv) {
        for (Parameter p : def.paramsOf(op)) {
            if (!ArgumentValidator.keyOf(p).equals(v.parameter()) || p instanceof PositionalParam) continue;
            List<String> names = new ArrayList<>(List.of("--" + p.name()));
            if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && np.shortAlias() != null)
                names.add("-" + np.shortAlias());
            for (String t : argv)
                for (String n : names) if (t.equals(n) || t.startsWith(n + "=")) return true;
        }
        return false;
    }

    /** A value as a shell takes it back: as it is where it is one plain word, else in single quotes. */
    private static String shellWord(String value) {
        return value.matches("[\\w@%+=:,./-]+") ? value : "'" + value.replace("'", "'\\''") + "'";
    }

    /**
     * The arguments picocli could not match, as violations: an unknown option ({@code --pattern: is not a parameter of
     * findFiles; …}), with the value after it taken as its own, and an argument no positional takes, {@code "x": is not
     * expected; …}.
     * <p>
     * Decided 2026-12-12 (round-16 feedback): rounds 11 to 15 each tightened the "did you mean" of surplus words, and
     * each round found new wrong hints, which agents ran, writes among them. The hints are cut down to a core that
     * cannot be wrong; a missing hint is cosmetic, a wrong one is not. A surplus word gets at most one of these:
     * <ol>
     *   <li>right after a list option's value, how to give several ({@code to give several, repeat the option:
     *       --hideTypes java --hideTypes adoc}), the words after it that are surplus too joining it; nothing where the
     *       option is given twice already, a word repeats a value given, a required option is missing or a word looks
     *       like an option ({@link #optionLike});</li>
     *   <li>right after an enum option's value, where the two make one of its values exactly: {@code --pinned 'not
     *       pinned'};</li>
     *   <li>right after a switch (the runner's {@code --json} too), a yes or a no: {@code --force is a switch; give
     *       --force} for a yes, {@code give --force=false, or leave it out} for a no ({@link #switchForm}, round 23);</li>
     *   <li>where there is none of these, no option is unknown, no {@code --} is typed and the command takes no
     *       positionals: the line where it is determined ({@link #coreLine}), {@code did you mean --id nosuch?} for
     *       one word, the whole command line for several;</li>
     *   <li>one word, where nothing is missing ({@link #oneWordHint}): the operation's only option, the one enum
     *       option not given whose value it is, {@code --format json}, an option's name ({@code --limit <int>}), or
     *       one more value of the one list option given.</li>
     * </ol>
     * A word right after a free-text option's value gets no hint, and the line no other: the note {@code a value with
     * spaces must be quoted as one word} it got from round 17 was removed in round 22, as agents followed it into wrong
     * writes ({@code set -i X -k prio B} wrote {@code --key 'prio B'}, {@code -v B} meant); the option hints rounds 16
     * and 17 had removed there were wrong too ({@code --text hi now} → {@code --priority now}, "hi now" meant).
     * Words after a typed {@code --} are values, however they look. An unknown option without a similar name is told
     * an option only where it is a one-letter one that can mean only that ({@link #byInitial}; rounds 17 and 18); the
     * one required option that is missing (round 9, narrowed in round 17) is no longer told: adir's {@code keysUnbind -r
     * T -w widget:tree -k Ctrl+A} was {@code --action}, and following it reported success and unbound nothing
     * (round-18 feedback). An option suggested for one
     * unknown option is not suggested for another (round 9). A missing option that a hint names is not reported as
     * {@code is required} besides: it is removed from {@code violations}, the validator's.
     */
    private static List<Violation> unmatchedViolations(ApiDefinition def, Operation op, List<String> unmatched,
                                                       List<Violation> violations, List<String> argv, String command,
                                                       Validation mode, java.nio.charset.@Nullable Charset errCs,
                                                       Map<String, Object> given) {
        List<Violation> out = new ArrayList<>();
        List<String> options = new ArrayList<>(), positionals = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) {
            if (p instanceof PositionalParam pp) positionals.add("<" + positionalLabel(pp) + ">");
            else options.add("--" + p.name());
        }
        // with the --format and --json the runner adds, which a misspelling is compared with too: --josn is --json
        // (round-15 feedback)
        List<String> known = new ArrayList<>(options);
        known.addAll(runnerOptions(def, op));
        boolean anyMissing = violations.stream().anyMatch(ArgumentValidator::isMissing);
        // the words after "--", which picocli takes as values however they look (round-15 feedback)
        java.util.Set<Integer> afterDashes = afterDashes(unmatched, argv, command);
        int from = Math.max(0, Math.min(argv.indexOf(command) + 1, argv.size()));
        boolean dashesTyped = argv.subList(from, argv.size()).contains("--");

        // first the unknown options' suggestions, so that a surplus word anywhere knows them: an option suggested for
        // one is not suggested for another, and a missing option it names is not "is required" besides (round-9)
        Map<String, List<String>> suggestionOf = new LinkedHashMap<>();
        java.util.Set<String> suggested = new java.util.LinkedHashSet<>();
        // the options the suggestions name, as --limit where one is shown -n (--limit)
        java.util.Set<String> dropped = new java.util.LinkedHashSet<>();
        // issues "--status open": an option and its value typed as one word (round-23 feedback)
        Map<String, Initial> joinedWord = new HashMap<>();
        for (int i = 0; i < unmatched.size(); i++) {
            String token = unmatched.get(i);
            if (!isOptionWord(token) || afterDashes.contains(i)) continue;
            Initial separate = separateWords(def, op, token, argv);
            if (separate != null) {
                joinedWord.put(token, separate);
                dropped.add(separate.option());
                continue;
            }
            String name = token.contains("=") ? token.substring(0, token.indexOf('=')) : token;
            if (suggestionOf.containsKey(name)) continue;
            // a one-letter option is told only by the one-letter rule: -Q was --q by similarity, where the rule says
            // -q (--q) or nothing (round-19 feedback)
            boolean oneLetter = name.matches("-[A-Za-z0-9]");
            // --h2, where --h takes a number: --h 2, before a similar name (round-21 feedback)
            Initial joined = token.contains("=") || valueAfter(token, argv, command) != null ? null
                    : numberJoined(def, op, name, argv);
            if (joined != null && !dropped.contains(joined.option())) {
                suggestionOf.put(name, List.of(joined.shown()));
                suggested.add(joined.shown());
                dropped.add(joined.option());
                continue;
            }
            List<String> similar = oneLetter ? List.of() : Suggestions.similar(name, known);
            // --hlp: --help and --version are options of every command, compared with after its own (round-11)
            // only where --help or --version in its place would be all that is typed: kbt's search -p KB -q alice
            // --versions a=1 was told --version, which refuses other words (round-27 feedback)
            if (similar.isEmpty() && !oneLetter && helpWouldWork(token, argv.subList(from, argv.size())))
                similar = Suggestions.similar(name, HELP_OPTIONS);
            List<String> suggestion = new ArrayList<>(similar);
            suggestion.removeAll(suggested);
            // never an option given already that takes one value: grant --plan team --plann basic is not told --plan,
            // which would be given twice; a list may be given again (decided 2026-12-12, round-24 feedback)
            suggestion.removeIf(o -> o.startsWith("--") && given.containsKey(o.substring(2))
                    && def.paramsOf(op).stream().anyMatch(p -> p.name().equals(o.substring(2)) && !(p instanceof ListParam)));
            // round 9 told --to a the one required option missing, round 17 where it was the only one left off; round
            // 18 found it wrong still (keysUnbind -k Ctrl+A → --action, which ran, reported success and did nothing):
            // removed. A one-letter option is told the option it can only mean (rounds 17, 18)
            if (similar.isEmpty()) {
                // listDir --p T, where -p is --path: -p (--path) (round-23 feedback)
                Initial alias = doubleDashAlias(def, op, name, valueAfter(token, argv, command), argv);
                Initial initial = alias != null ? alias
                        : byInitial(def, op, name, valueAfter(token, argv, command), argv);
                if (initial != null && !dropped.contains(initial.option())) {
                    suggestion = List.of(initial.shown());
                    dropped.add(initial.option());
                } else if (initial == null && versionMeant(def, name, argv.subList(from, argv.size())))
                    // cards -v alone, where no command of the API has -v: the version (round-21 feedback)
                    suggestion = List.of("-V (--version)");
            } else dropped.addAll(suggestion);
            suggested.addAll(suggestion);
            suggestionOf.put(name, suggestion);
        }
        for (String option : dropped) dropRequired(violations, def, op, option);
        boolean anyUnknownOption = !suggestionOf.isEmpty();

        // the words right after an option's value or a switch, which belong to it or to nothing (round 8, round 16)
        Map<Integer, Run> runs = runs(def, op, unmatched, argv, command, mode, given, anyMissing);
        java.util.Set<Integer> inRun = new java.util.HashSet<>();
        for (Run run : runs.values()) inRun.addAll(run.indexes());
        // --pinned not pinned: the hint says the whole value, so "not" is not reported as no value of the enum besides
        for (Run run : runs.values())
            if (run.fixes() != null)
                violations.removeIf(v -> v.parameter().equals(run.fixes()) && v.rule().equals("enum"));
        // the other surplus words: not options, not the value of an unknown option, in no run
        List<Integer> words = new ArrayList<>();
        boolean valueNext = false;
        for (int i = 0; i < unmatched.size(); i++) {
            String token = unmatched.get(i);
            if (isOptionWord(token) && !afterDashes.contains(i)) {
                valueNext = !token.contains("=");
                continue;
            }
            if (valueNext) {
                valueNext = false;
                continue;
            }
            // –-root T: an option, with its value, which the dash hint names; no word for the line's hints, which
            // took T for --path and so dropped its "is required" unsaid (round-32 feedback)
            if (!afterDashes.contains(i) && !inRun.contains(i) && dashMeant(def, op, token, known, errCs) instanceof String[] d) {
                valueNext = d[2] != null && !token.contains("=");
                continue;
            }
            if (!inRun.contains(i)) words.add(i);
        }
        // the line, where nothing else may be meant (round-16 feedback)
        Map<Integer, String> lineHint = new HashMap<>();
        java.util.Set<Integer> covered = new java.util.HashSet<>();
        boolean hintsAllowed = !words.isEmpty() && !anyUnknownOption && runs.isEmpty() && !dashesTyped
                && positionals.isEmpty();
        List<String> wordTexts = words.stream().map(unmatched::get).toList();
        List<Parameter> line = hintsAllowed ? coreLine(def, op, wordTexts, violations, argv, mode) : null;
        if (line != null) {
            StringBuilder options0 = new StringBuilder();
            for (int w = 0; w < words.size(); w++)
                options0.append(options0.isEmpty() ? "" : " ").append("--").append(line.get(w).name()).append(' ')
                        .append(shellWord(wordTexts.get(w)));
            // several words: the whole command line, which shows that the options replace them (round-14 feedback)
            String hint = words.size() == 1 ? options0.toString()
                    : correctedLine(def, op, unmatched, new java.util.HashSet<>(words), argv, command,
                    options0.toString());
            if (hint != null) {
                lineHint.put(words.get(0), hint);
                covered.addAll(words.subList(1, words.size()));
                for (Parameter p : line) dropRequired(violations, def, op, "--" + p.name());
            }
        } else if (hintsAllowed && words.size() == 1 && !anyMissing) {
            String hint = oneWordHint(def, op, wordTexts.get(0), argv, mode, given);
            if (hint != null) lineHint.put(words.get(0), hint);
        }

        boolean afterUnknownOption = false;
        java.util.Set<String> reported = new java.util.HashSet<>();
        for (int i = 0; i < unmatched.size(); i++) {
            String token = unmatched.get(i);
            if (isOptionWord(token) && !afterDashes.contains(i) && joinedWord.containsKey(token)) {
                afterUnknownOption = false;
                if (reported.add(token)) out.add(new Violation(token, token, "unknown",
                        "the option and its value are separate words: " + joinedWord.get(token).shown()));
            } else if (isOptionWord(token) && !afterDashes.contains(i)) {
                String name = token.contains("=") ? token.substring(0, token.indexOf('=')) : token;
                afterUnknownOption = !token.contains("=");
                // one violation per unknown name, however often it is given; the options listed once, with the first
                if (!reported.add(name)) continue;
                List<String> mean = suggestionOf.getOrDefault(name, List.of());
                String message = options.isEmpty()
                        ? "is not a parameter of " + op.name() + ", which takes no options of its own"
                                + (mean.isEmpty() ? "" : "; did you mean " + String.join(", ", mean) + "?")
                        : ArgumentValidator.unknownMessage(op.name(), name, known, "options", reported.size() == 1,
                                suggestionOf.getOrDefault(name, List.of()));
                String note = noFormatOption(def, op, name);
                if (note != null) message = ArgumentValidator.withNote(message, op.name(), note);
                // --root:, which read "--root::"; quoted where it is no plain option (decided 2026-12-12, round-31)
                String shownName = PLAIN_OPTION.matcher(name).matches() ? name : ArgumentValidator.showWord(name);
                out.add(new Violation(shownName, shownName, "unknown", message));
            } else if (afterUnknownOption) {
                afterUnknownOption = false;   // the value of the unknown option before it
            } else if (covered.contains(i)) {
                // a word a hint before it already names
            } else if (dashMeant(def, op, token, known, errCs) instanceof String[] dash) {
                // —r, a typographic dash where an option is meant (decided 2026-12-12, round-31 feedback)
                String shown = ArgumentValidator.showWord(token);
                out.add(new Violation(shown, shown, "unknown", "did you mean " + dash[0] + "? (" + dash[1] + ")"));
                // its value, the word after it, is no surplus word besides
                if (dash[2] != null && !token.contains("=") && i + 1 < unmatched.size()) covered.add(i + 1);
                // nor is the option it names reported as required besides (round-32 feedback)
                String meant = dash[0].contains("=") ? dash[0].substring(0, dash[0].indexOf('=')) : dash[0];
                for (Parameter p : def.paramsOf(op)) {
                    boolean named = ("--" + p.name()).equals(meant) || p instanceof com.calpano.uniapi.model.param
                            .NamedParameter np && np.shortAlias() != null && ("-" + np.shortAlias()).equals(meant);
                    if (!named) continue;
                    String key = ArgumentValidator.keyOf(p);
                    violations.removeIf(v -> v.rule().equals("required") && v.parameter().equals(key)
                            && v.path().equals(key));
                }
            } else {
                String shown = ArgumentValidator.showWord(token);
                String hint = positionals.isEmpty() ? op.name() + " takes no positional arguments"
                        : op.name() + " takes only " + String.join(" ", positionals);
                Run run = runs.get(i);
                if (run != null && run.indexes().get(0) == i && run.hint() != null) {
                    covered.addAll(run.indexes());
                    hint = run.replaces() ? run.hint() : hint + "; " + run.hint();
                } else if (isOptionWord(token)) {
                    // send_message -- --target bob: after "--" a word is no option, so not "did you mean
                    // --target?" for --target (round-15 feedback)
                    hint += "; after \"--\" every word is a value, not an option";
                } else if (lineHint.containsKey(i)) {
                    hint += "; did you mean " + lineHint.get(i) + "?";
                }
                out.add(new Violation(shown, shown, "unknown", "is not expected; " + hint));
            }
        }
        return out;
    }

    /** An option as typed that needs no quotes: {@code --root}, {@code -r}. */
    private static final java.util.regex.Pattern PLAIN_OPTION = java.util.regex.Pattern.compile("--?[A-Za-z0-9_$][A-Za-z0-9_$.-]*");

    /** The dashes a word may start with in the place of {@code -}, by name. */
    private static final Map<Character, String> DASHES = Map.of('\u2010', "U+2010 HYPHEN",
            '\u2011', "U+2011 NON-BREAKING HYPHEN", '\u2012', "a figure dash", '\u2013', "an en dash", '\u2014', "an em dash",
            '\u2015', "a horizontal bar", '\u2212', "a minus sign");

    /**
     * A word that starts with a typographic dash, {@code —r}, {@code –-root} ({@code \u2014}, {@code \u2013}, {@code
     * \u2212}: what a word processor or chat makes of {@code -} and {@code --}), where putting {@code -} or {@code --}
     * for its leading dashes gives exactly one option of the command, {@code known} or a short alias: {@code [the
     * option as meant (with its =value), the note "— is an em dash, not a hyphen", non-null where the option takes a
     * value]}. Null where no dash is typographic, or neither or both give an option: a hint must be right. Decided
     * 2026-12-12 (round-31 feedback). U+2010 and U+2011 are named by their Unicode names and set against the ASCII
     * hyphen-minus, {@code (\u2010 is U+2010 HYPHEN, not the ASCII hyphen-minus)}, where round 31 said {@code a hyphen
     * (U+2010), not a hyphen}. Decided 2026-12-12 (round-32 feedback).
     */
    private static String @Nullable [] dashMeant(ApiDefinition def, Operation op, String token, List<String> known,
                                                java.nio.charset.@Nullable Charset errCs) {
        Map<String, Object> options = new LinkedHashMap<>();
        for (String k : known) options.put(k, k);
        for (Parameter p : def.paramsOf(op)) {
            if (p instanceof PositionalParam) continue;
            options.put("--" + p.name(), p);
            if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && np.shortAlias() != null)
                options.put("-" + np.shortAlias(), p);
        }
        return dashHint(token, options, option -> {
            Object p = options.get(option);
            return p instanceof Parameter && !(p instanceof Flag) || option.equals("--format")
                    || option.equals("--output-format");
        }, errCs);
    }

    /**
     * {@link #dashMeant} for a word and the options given as a map from the option, with its dashes, to what it stands
     * for: two spellings that stand for the same thing are one option, {@code -q} and {@code --q} of kbt's {@code
     * search}, of which the one with as many dashes as typed is named ({@code –q} is {@code -q}). Decided 2026-12-12
     * (round-33 feedback): such an option got no hint, as both spellings matched. A dash {@code errCs} cannot encode is
     * named by its code point and name, {@code (U+2013 EN DASH, not a hyphen)}, where {@code (? is an en dash, not a
     * hyphen)} was written (round-33 feedback).
     */
    private static String @Nullable [] dashHint(String token, Map<String, Object> options,
                                                java.util.function.Predicate<String> takesValue,
                                                java.nio.charset.@Nullable Charset errCs) {
        int end = 0;
        java.util.Set<Character> typographic = new java.util.LinkedHashSet<>();
        while (end < token.length() && (token.charAt(end) == '-' || DASHES.containsKey(token.charAt(end)))) {
            if (token.charAt(end) != '-') typographic.add(token.charAt(end));
            end++;
        }
        if (typographic.isEmpty() || end == token.length()) return null;
        String rest = token.substring(end);
        String name = rest.contains("=") ? rest.substring(0, rest.indexOf('=')) : rest;
        List<String> meant = new ArrayList<>();
        for (String dashes : List.of("-", "--")) if (options.containsKey(dashes + name)) meant.add(dashes + name);
        // -q and --q of one option: one option, spelled with as many dashes as typed
        if (meant.size() == 2 && options.get(meant.get(0)) == options.get(meant.get(1)))
            meant = List.of(end == 1 ? meant.get(0) : meant.get(1));
        if (meant.size() != 1) return null;
        String option = meant.getFirst();
        java.nio.charset.CharsetEncoder encoder = errCs == null ? null : errCs.newEncoder();
        List<String> notes = new ArrayList<>();
        for (char c : typographic)
            notes.add(encoder == null || encoder.canEncode(c) ? c + " is " + DASHES.get(c)
                    : String.format("U+%04X ", (int) c) + Character.getName(c));
        // U+2010 and U+2011 are hyphens themselves: "not a hyphen" would be wrong (round-32 feedback)
        boolean hyphens = typographic.contains('\u2010') || typographic.contains('\u2011');
        String note = String.join(" and ", notes) + (hyphens ? ", not the ASCII hyphen-minus"
                : notes.size() == 1 ? ", not a hyphen" : ", not hyphens");
        return new String[]{option + rest.substring(name.length()), note, takesValue.test(option) ? "value" : null};
    }

    /**
     * The indexes in {@code unmatched} of the words after the first {@code --} after the command's name: the words at
     * the end of both, matched from the end up to the {@code --}.
     */
    private static java.util.Set<Integer> afterDashes(List<String> unmatched, List<String> argv, String command) {
        java.util.Set<Integer> after = new java.util.HashSet<>();
        int from = Math.max(0, Math.min(argv.indexOf(command) + 1, argv.size()));
        int dashes = argv.subList(from, argv.size()).indexOf("--");
        if (dashes < 0) return after;
        dashes += from;
        int u = unmatched.size() - 1;
        for (int t = argv.size() - 1; t > dashes && u >= 0; t--)
            if (argv.get(t).equals(unmatched.get(u))) after.add(u--);
        return after;
    }

    /**
     * The options surplus words are the values of, one word each, in the order of the words: where every word goes to
     * a required option that is missing, in the order the options are declared, and every missing one gets a word,
     * so that the whole line is determined; null where anything else could be meant. Decided 2026-12-12 (round-16
     * feedback), replacing the readings of round 13 to 15, which counted what else the words could be and missed some:
     * <ul>
     *   <li>each word fits its option's type, and a required list takes the only word (with more, it could take
     *       several: {@code merge -g people Alice Bob});</li>
     *   <li>no option that is not on the command line, of any kind, could take a word as well ({@link #othersTake}):
     *       an optional text option, a defaulted number or enum, a list, an option of the API's; {@code findFiles -r T
     *       5} is not {@code --query 5}, {@code --limit} taking {@code 5}; {@code send_message bob hello} is not told,
     *       {@code --from_name} taking either;</li>
     *   <li>no word is {@link #blocked} (a format, {@code true}, {@code name=value}, like an option's name, near an
     *       enum value).</li>
     * </ul>
     */
    private static @Nullable List<Parameter> coreLine(ApiDefinition def, Operation op, List<String> words,
                                                      List<Violation> violations, List<String> argv, Validation mode) {
        java.util.Set<String> missing = missingKeys(violations);
        if (missing.isEmpty() || missing.size() != words.size()) return null;
        List<Parameter> targets = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) if (missing.contains(ArgumentValidator.keyOf(p))) targets.add(p);
        if (targets.size() != words.size()) return null;
        for (Parameter p : targets) {
            ParameterType type = valueType(p);
            ParameterType resolved = type == null ? null : resolvedOrNull(def, type);
            if (resolved == null || resolved instanceof BooleanType || resolved instanceof StreamInType) return null;
            if (p instanceof ListParam && words.size() > 1) return null;
        }
        for (int w = 0; w < words.size(); w++) {
            String word = words.get(w);
            if (!fitsWord(def, targets.get(w), word, mode) || blocked(def, op, word, argv)
                    || othersTake(def, op, word, targets, argv, mode)) return null;
        }
        return targets;
    }

    /**
     * The hint for the one surplus word of a line where nothing is missing and nothing else is wrong, or null; the
     * first of these (decided 2026-12-12, round-16 feedback):
     * <ul>
     *   <li>the operation's only option, where its type takes the word: {@code bcard files docs} → {@code --root
     *       docs};</li>
     *   <li>the one enum option not on the command line that has the word as a value or a synonym, in any case:
     *       {@code counts done} → {@code --state done}, {@code reviewMark … failed} → {@code --result failed};</li>
     *   <li>a result format, where the command has {@code --format} and neither it nor {@code --json} is given, and
     *       the word is no switch's name: {@code reviewNotes -r T json} → {@code --format json};</li>
     *   <li>an option's name, of an option not given: {@code counts prio} → {@code --prio <text>}, which no agent can
     *       run as it is;</li>
     *   <li>one more value of the one list option given once, where the word repeats none of its values and no option
     *       not given could take it.</li>
     * </ul>
     * Lost in round 16: a switch's name ({@code dry} → {@code --dryRun}), a word near an enum value ({@code nwo} →
     * {@code --priority now}), a number or a path for the one option that takes it ({@code issues 5}, {@code issue
     * --id X ./docs}).
     */
    private static @Nullable String oneWordHint(ApiDefinition def, Operation op, String word, List<String> argv,
                                                Validation mode, Map<String, Object> given) {
        List<Parameter> params = def.paramsOf(op);
        if (params.size() == 1 && valueOption(def, params.get(0)) && !given(def, op, params.get(0), argv)
                && fitsWord(def, params.get(0), word, mode) && !blocked(def, op, word, argv))
            return "--" + params.get(0).name() + " " + shellWord(word);
        List<Parameter> claimers = claimers(def, op, word, argv);
        // as typed, where the enum takes it so (DONE for a case-sensitive done is no hint: it would fail again)
        if (claimers.size() == 1 && !plainBlocked(def, op, word) && fitsWord(def, claimers.get(0), word, mode))
            return "--" + claimers.get(0).name() + " " + shellWord(word);
        if (!claimers.isEmpty()) return null;
        String format = formatWord(def, op, word, argv);
        if (format != null) return format;
        String bare = bareName(word);
        for (Parameter p : params) {
            if (!valueOption(def, p) || bare.isEmpty() || !bareName(p.name()).equals(bare)) continue;
            if (given(def, op, p, argv) || isFormatName(def, op, word)) return null;
            ParameterType resolved = resolvedOrNull(def, valueType(p));
            return "--" + p.name() + " " + (resolved == null ? "<value>"
                    : label(p.name(), resolved, p instanceof ListParam lp && lp.split() != null));
        }
        if (blocked(def, op, word, argv) || othersTake(def, op, word, List.of(), argv, mode)) return null;
        return givenListHint(def, op, word, given, argv, mode);
    }

    /** {@code --format json} for a word that is one of the command's formats, where that is all it can be; else null. */
    private static @Nullable String formatWord(ApiDefinition def, Operation op, String word, List<String> argv) {
        if (!isFormatName(def, op, word)) return null;
        String option = formatOption(def, op);
        String json = jsonOption(def, op);
        if (argv.stream().anyMatch(t -> t.equals(option) || t.startsWith(option + "=") || t.equals(json))) return null;
        // a switch's or an option's name too (bcard's issues text, with a --text switch): which is meant cannot be told
        List<String> names = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) if (!(p instanceof PositionalParam)) names.add(p.name());
        String bare = bareName(word);
        if (names.stream().anyMatch(n -> bareName(n).equals(bare)) || !Suggestions.similar(word, names).isEmpty())
            return null;
        for (ResultFormat f : cliFormats(op.result())) if (f.name().equalsIgnoreCase(word)) return option + " " + f.name();
        return null;
    }

    /**
     * The format {@code --format} asks for: by its name, {@code json}, or by its media type, with or without parameters,
     * {@code application/json; charset=utf-8} ({@link FormatNegotiator#names}), as REST and MCP take a {@code format}
     * argument since round 33; empty where none, or more than one, has that media type. Decided 2026-12-12 (round-34
     * feedback): {@code --format application/json} was refused with {@code must be one of json, text}.
     */
    private static java.util.Optional<ResultFormat> cliFormat(String asked, List<ResultFormat> formats) {
        java.util.Optional<ResultFormat> byName = FormatNegotiator.byName(asked, formats);
        if (byName.isPresent() || !asked.contains("/")) return byName;
        List<ResultFormat> typed = formats.stream().filter(f -> FormatNegotiator.names(f, asked)).toList();
        return typed.size() == 1 ? java.util.Optional.of(typed.getFirst()) : java.util.Optional.empty();
    }

    /** Whether a word is one of the formats of a command that has {@code --format}. */
    private static boolean isFormatName(ApiDefinition def, Operation op, String word) {
        if (op.result() == null) return false;
        List<ResultFormat> formats = cliFormats(op.result());
        return formats.size() >= 2 && formats.stream().anyMatch(f -> f.name().equalsIgnoreCase(word));
    }

    /**
     * Whether a surplus word is never given to an option by a hint: {@link #plainBlocked}, or near a value of an enum
     * option not on the command line (not the value itself): {@code nwo}, {@code faild}.
     */
    private static boolean blocked(ApiDefinition def, Operation op, String word, List<String> argv) {
        return plainBlocked(def, op, word) || nearEnumValue(def, op, word, argv);
    }

    /**
     * Whether a word is {@code true} or {@code false}, has a {@code =} ({@code dryRun=true}), is a result format of
     * the command, or is {@link #optionLike} an option's name.
     */
    private static boolean plainBlocked(ApiDefinition def, Operation op, String word) {
        return word.equalsIgnoreCase("true") || word.equalsIgnoreCase("false") || word.contains("=")
                || isFormatName(def, op, word) || optionLike(def, op, word);
    }

    /**
     * Whether a word looks like an option meant without its dashes: the name of one of the command's options, its
     * {@code --format} or {@code --json}, without case, dashes and underscores, a beginning of one (three letters or
     * more), a misspelling or an abbreviation ({@link Suggestions#similar}), also before a {@code =}: {@code priority},
     * {@code for} for {@code --force}, {@code tex} for {@code --text}, {@code dryRun=true}.
     */
    static boolean optionLike(ApiDefinition def, Operation op, String word) {
        String name = word.contains("=") ? word.substring(0, word.indexOf('=')) : word;
        String bare = bareName(name);
        if (bare.isEmpty()) return false;
        List<String> names = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) if (!(p instanceof PositionalParam)) names.add(p.name());
        for (String r : runnerOptions(def, op)) names.add(r.replaceFirst("^-+", ""));
        for (String n : names) {
            String b = bareName(n);
            if (b.equals(bare) || bare.length() >= 3 && b.startsWith(bare)) return true;
        }
        return !Suggestions.similar(name, names).isEmpty();
    }

    /** Whether a word is near a value or synonym of an enum option not on the command line, but none of them. */
    private static boolean nearEnumValue(ApiDefinition def, Operation op, String word, List<String> argv) {
        for (Parameter p : def.paramsOf(op)) {
            ParameterType type = valueType(p);
            if (type == null || !(resolvedOrNull(def, type) instanceof StringType st) || st.enumValues().isEmpty())
                continue;
            if (given(def, op, p, argv) || enumHas(st, word)) continue;
            List<String> spellings = new ArrayList<>(st.enumValues());
            spellings.addAll(st.enumSynonyms().keySet());
            String prefix = st.enumOptionalPrefix();
            if (prefix != null)
                for (String v : st.enumValues()) if (v.startsWith(prefix)) spellings.add(v.substring(prefix.length()));
            if (!Suggestions.similar(word, spellings).isEmpty()) return true;
        }
        return false;
    }

    /**
     * Whether an option not on the command line, other than {@code targets}, could take the word: its type, pattern
     * or enum takes it, or it takes a file ({@code --input}). Booleans take {@code true} and {@code false} only, which
     * are {@link #blocked}; the runner's {@code --format} takes its formats only, blocked too.
     */
    private static boolean othersTake(ApiDefinition def, Operation op, String word, List<Parameter> targets,
                                      List<String> argv, Validation mode) {
        for (Parameter p : def.paramsOf(op)) {
            if (targets.contains(p) || p instanceof PositionalParam || p instanceof Flag || given(def, op, p, argv))
                continue;
            ParameterType type = valueType(p);
            ParameterType resolved = type == null ? null : resolvedOrNull(def, type);
            if (resolved == null || resolved instanceof BooleanType) continue;
            if (resolved instanceof StreamInType || fitsWord(def, p, word, mode)) return true;
        }
        return false;
    }

    /** Whether an option takes one value as a word: not a flag, a boolean, a stream or a positional. */
    private static boolean valueOption(ApiDefinition def, Parameter p) {
        ParameterType type = valueType(p);
        ParameterType resolved = type == null ? null : resolvedOrNull(def, type);
        return resolved != null && !(resolved instanceof BooleanType) && !(resolved instanceof StreamInType);
    }

    /** Whether an option is on the command line. */
    private static boolean given(ApiDefinition def, Operation op, Parameter p, List<String> argv) {
        String key = ArgumentValidator.keyOf(p);
        return onCommandLine(def, op, new Violation(key, key, "x", ""), argv);
    }

    /** The keys of the required parameters the violations say are missing. */
    private static java.util.Set<String> missingKeys(List<Violation> violations) {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Violation v : violations)
            if (v.rule().equals("required") && v.path().equals(v.parameter())) keys.add(v.parameter());
        return keys;
    }

    /** The type of one value of an option: a single one's, a list's item type; null for a positional. */
    private static @Nullable ParameterType valueType(Parameter p) {
        return p instanceof SingleParam sp ? sp.type() : p instanceof ListParam lp ? lp.itemType() : null;
    }

    /** Whether an option's type takes a word as text. */
    private static boolean fitsWord(ApiDefinition def, Parameter p, String word, Validation mode) {
        ParameterType type = valueType(p);
        return type != null && ArgumentValidator.checkValue(def, type, word, p.name(),
                mode == Validation.OFF ? Validation.LENIENT : mode, true).isEmpty();
    }

    /** A name as it is compared with a word: lower case, without dashes, underscores and spaces. */
    private static String bareName(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).replaceAll("[-_\\s]", "");
    }

    private static @Nullable ParameterType resolvedOrNull(ApiDefinition def, @Nullable ParameterType type) {
        if (type == null) return null;
        try {
            return def.resolve(type);
        } catch (IllegalArgumentException unresolvable) {
            return null;
        }
    }

    /**
     * Whether a type is an enum that has the word as one of its values or synonyms, in any case, with or without its
     * optional prefix: {@code failed}, {@code FAIL}, {@code red} for {@code @red}.
     */
    private static boolean enumHas(ParameterType resolved, String word) {
        if (!(resolved instanceof StringType st) || st.enumValues().isEmpty()) return false;
        List<String> names = new ArrayList<>(st.enumValues());
        names.addAll(st.enumSynonyms().keySet());
        String prefix = st.enumOptionalPrefix();
        for (String name : names) {
            if (name.equalsIgnoreCase(word)) return true;
            if (prefix != null && name.startsWith(prefix) && name.substring(prefix.length()).equalsIgnoreCase(word))
                return true;
        }
        return false;
    }

    /**
     * The options not on the command line whose enum has the word ({@link #enumHas}). Decided 2026-12-11 (round-13
     * feedback): {@code failed}, a value of the defaulted {@code --result}, was suggested for the text option
     * {@code --reviewer}, which inverted the verdict.
     */
    private static List<Parameter> claimers(ApiDefinition def, Operation op, String word, List<String> argv) {
        List<Parameter> found = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) {
            ParameterType resolved = resolvedOrNull(def, valueType(p));
            if (resolved != null && !given(def, op, p, argv) && enumHas(resolved, word)) found.add(p);
        }
        return found;
    }

    /**
     * How to give a surplus word to the one list option on the command line whose item type takes it, where the word
     * does not follow its value: {@code merge --ids Carol --into Y Person} would be told {@code to give several, repeat
     * the option: --ids Carol --ids Person}. Only the values given that are valid are copied. Null where no list option
     * or several take it, where it is given more than once, or where the word is one of its values (round 16: kbt's
     * {@code merge -g people --ids Alice --ids Bob Alice}). Decided 2026-12-11 (round-9 feedback).
     */
    private static @Nullable String givenListHint(ApiDefinition def, Operation op, String word, Map<String, Object> given,
                                                  List<String> argv, Validation mode) {
        String hint = null;
        for (Parameter p : def.paramsOf(op)) {
            if (!(p instanceof ListParam list) || !given.containsKey(ArgumentValidator.keyOf(p))) continue;
            if (!itemFits(def, list, word, mode)) continue;
            if (hint != null) return null;
            List<String> values = givenValues(def, list, given, mode);
            if (occurrences(def, op, list, argv) != 1 || values.contains(word)) return null;
            values.add(word);
            hint = severalHint(list, values);
        }
        return hint;
    }

    /** The valid values a list option was given, as text. */
    private static List<String> givenValues(ApiDefinition def, ListParam list, Map<String, Object> given,
                                            Validation mode) {
        List<String> values = new ArrayList<>();
        if (given.get(ArgumentValidator.keyOf(list)) instanceof List<?> l)
            for (Object v : l) if (v != null && itemFits(def, list, String.valueOf(v), mode)) values.add(String.valueOf(v));
        return values;
    }

    /** How often an option is on the command line, by any of its names, with or without {@code =}. */
    private static int occurrences(ApiDefinition def, Operation op, Parameter p, List<String> argv) {
        List<String> names = new ArrayList<>(List.of("--" + p.name()));
        if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && np.shortAlias() != null)
            names.add("-" + np.shortAlias());
        int n = 0;
        for (String t : argv) for (String name : names) if (t.equals(name) || t.startsWith(name + "=")) n++;
        return n;
    }

    /** Whether a list's item type takes a word as text. */
    private static boolean itemFits(ApiDefinition def, ListParam list, String word, Validation mode) {
        return ArgumentValidator.checkValue(def, list.itemType(), word, list.name(),
                mode == Validation.OFF ? Validation.LENIENT : mode, true).isEmpty();
    }

    /**
     * {@code to give several, repeat the option: --ids a --ids b}, or for a list that splits {@code … repeat the option
     * or separate them with commas: --prio A,B}.
     */
    private static String severalHint(ListParam list, List<String> values) {
        String option = "--" + list.name();
        if (list.split() != null)
            return "to give several, repeat the option or separate them with " + separatorWords(list.split()) + ": "
                    + option + " " + shellWord(String.join(list.split(), values));
        StringBuilder b = new StringBuilder();
        for (String v : values) b.append(b.isEmpty() ? "" : " ").append(option).append(' ').append(shellWord(v));
        return "to give several, repeat the option: " + b;
    }

    /**
     * Whether a word on the command line is an option, not a value: a dash and more, and not a number, nor a word that
     * starts with a negative number ({@code -10,0,100,100}, a value as {@code -1} is; round-21 feedback).
     */
    private static boolean isOptionWord(String token) {
        return token.startsWith("-") && token.length() > 1 && !isNumber(token) && !startsNegative(token);
    }

    /**
     * Whether a word an {@link #extraCommand extra command}'s handler is given is meant as an option: {@code -x},
     * {@code --port}, {@code --port=80}, but not {@code -}, {@code --} (the end of the options), a negative number ({@code -1}, {@code -.5}) or a word that
     * starts with one ({@code -10,0,100,100}), as the CLI tells them for an operation; and a word that starts with a
     * typographic dash ({@code U+2010} to {@code U+2015}, {@code U+2212}: {@code –-port}, {@code —w}), which
     * a word processor or chat made of {@code -} or {@code --}. A handler gives such a word to {@link #usageError}, which
     * tells an unknown option and names a typographic dash, rather than take it for a value. Decided 2026-12-12
     * (round-34 feedback): bcard, cardui, shannon and kbt each wrote their own.
     */
    public static boolean looksLikeOption(String word) {
        if (word.length() > 1 && DASHES.containsKey(word.charAt(0))) return true;
        return !word.equals("--") && isOptionWord(word);
    }

    /** {@code -1…}, {@code -.5…}: a word that starts with a negative number. */
    private static boolean startsNegative(String token) {
        return token.matches("-\\.?\\d.*");
    }

    /** Removes {@code --x: is required} where a hint already names {@code --x}: one thing wrong, said once. */
    private static void dropRequired(List<Violation> violations, ApiDefinition def, Operation op, String option) {
        for (Parameter p : def.paramsOf(op)) {
            if (!("--" + p.name()).equals(option)) continue;
            String key = ArgumentValidator.keyOf(p);
            violations.removeIf(v -> v.rule().equals("required") && v.parameter().equals(key) && v.path().equals(key));
        }
    }

    /**
     * Surplus words right after an option's value or a switch, by the index of each in {@code unmatched}: their
     * indexes in {@code unmatched}, and the hint the first is told, or null for none (the words are then reported
     * each without one, and no other hint is given on the line); {@code replaces}: the hint replaces "takes no
     * positional arguments"; {@code fixes}: the key of the option whose value the hint completes, whose own violation
     * (an enum's {@code got "not"}) the hint replaces, or null.
     */
    private record Run(List<Integer> indexes, @Nullable String hint, boolean replaces, @Nullable String fixes) {
        Run(List<Integer> indexes, @Nullable String hint, boolean replaces) {
            this(indexes, hint, replaces, null);
        }
    }

    /**
     * The start of the hint for words that make one of an enum's values with the option's value, exactly: {@code a
     * value with spaces must be quoted as one word: --pinned 'not pinned'} (round 17). Round 17 also gave it alone, as
     * a note naming no option, after a free-text option's value; agents followed that note into wrong writes, and round
     * 22 removed it (decided 2026-12-12): bcard's {@code set -i X -k prio B} wrote the key {@code prio B}, {@code -v B}
     * meant; adir's {@code reviewMark -r T -c a.txt ok} recorded a verdict on the file {@code a.txt ok}, {@code -o ok}
     * meant.
     */
    static final String QUOTE_NOTE = "a value with spaces must be quoted as one word";

    /** Words that answer a switch as if it took a word: {@code --force yes}. */
    private static final java.util.Set<String> YES_NO = java.util.Set.of("yes", "no", "y", "n", "on", "off", "1", "0",
            "enable", "enabled", "disable", "disabled");

    /** The words of {@link #YES_NO} that say no. */
    private static final java.util.Set<String> NO_WORDS = java.util.Set.of("no", "n", "off", "0", "disable",
            "disabled");

    /**
     * The surplus words that follow an option's value or a switch ({@link Run}), by the index of each:
     * <ul>
     *   <li>after a list option's value, the words its item type takes: {@code -H java adoc pdf} is a run of {@code
     *       adoc} and {@code pdf} after {@code --hideTypes java}, told {@code to give several, repeat the option: …};
     *       the run ends at a word the item type does not take, so {@code --prio A stray} is none (round 8). No hint
     *       (round 16) where the option is on the command line twice already, a word repeats a value given, a required
     *       option is missing, or a word is {@link #optionLike}: kbt's {@code merge -g people --ids Alice --ids Bob
     *       Alice} was {@code --ids Bob --ids Alice}, {@code put … --versions v1 dryRun=true} {@code --versions v1
     *       --versions dryRun=true}, which an agent ran: a write;</li>
     *   <li>after an enum option's value, the words that make one of its values with it, exactly: {@code --pinned not
     *       pinned} is told {@code --pinned 'not pinned'} (round 17);</li>
     *   <li>after the value of a text option without an enum, the words up to the next option: no hint, and no other
     *       hint on the line (round 22 removed the note {@link #QUOTE_NOTE}, which agents followed into wrong writes;
     *       rounds 16 and 17 had removed the option hints there, which were wrong too).</li>
     *   <li>after a switch, the runner's {@code --json} too, a yes or no ({@link #YES_NO}): {@code --force is a switch;
     *       give --force} or {@code give --force=false, or leave it out}, the form the word meant ({@link #switchForm}).</li>
     * </ul>
     */
    private static Map<Integer, Run> runs(ApiDefinition def, Operation op, List<String> unmatched, List<String> argv,
                                          String command, Validation mode, Map<String, Object> given,
                                          boolean anyMissing) {
        Map<Integer, Run> runs = new HashMap<>();
        Map<String, Parameter> byName = byName(def, op);
        int from = Math.max(0, Math.min(argv.indexOf(command) + 1, argv.size()));
        List<String> tokens = argv.subList(from, argv.size());
        int dashes = tokens.indexOf("--");
        int[] unmatchedAt = unmatchedAt(def, op, unmatched, tokens);
        // the runner's --json, a switch too (round-17 feedback)
        List<String> runner = runnerOptions(def, op);
        String jsonSwitch = runner.contains(jsonOption(def, op)) ? jsonOption(def, op) : null;
        for (int t = 0; t < tokens.size(); t++) {
            if (dashes >= 0 && t > dashes) break;
            if (unmatchedAt[t] < 0 || isOptionWord(tokens.get(t))) continue;
            if (t > 0 && unmatchedAt[t - 1] >= 0) continue;   // not the first of a run
            // the option and its value right before the run, or the switch
            Parameter option = null;
            String value = null;
            String prev = t >= 1 ? tokens.get(t - 1) : null;
            if (prev != null && prev.contains("=") && isOptionWord(prev)
                    && byName.get(prev.substring(0, prev.indexOf('='))) != null) {
                option = byName.get(prev.substring(0, prev.indexOf('=')));
                value = prev.substring(prev.indexOf('=') + 1);
            } else if (prev != null && (isSwitch(def, byName.get(prev)) || prev.equals(jsonSwitch))) {
                String word = tokens.get(t);
                if (YES_NO.contains(word.toLowerCase(java.util.Locale.ROOT))) {
                    Parameter sw = byName.get(prev);
                    String name = sw != null ? "--" + sw.name() : prev;
                    runs.put(unmatchedAt[t], new Run(List.of(unmatchedAt[t]), name + " is a switch; "
                            + switchForm(name, word, sw != null && onByDefault(def, sw)), true));
                }
                continue;
            } else if (t >= 2 && byName.get(tokens.get(t - 2)) != null && !isOptionWord(prev)
                    && !isSwitch(def, byName.get(tokens.get(t - 2)))) {
                option = byName.get(tokens.get(t - 2));
                value = prev;
            }
            if (option == null || isSwitch(def, option)) continue;
            List<Integer> indexes = new ArrayList<>();
            List<String> words = new ArrayList<>();
            if (option instanceof ListParam list) {
                // --pinned not pinned, where --pinned is a list of an enum (bcard's, which splits, in any case, with
                // synonyms): the quote hint as for a single enum option (round-18 feedback)
                if (resolvedOrNull(def, list.itemType()) instanceof StringType ist && !ist.enumValues().isEmpty()) {
                    String split = list.split();
                    String last = split != null && !split.isEmpty() && value.contains(split)
                            ? value.substring(value.lastIndexOf(split) + split.length()).strip() : value;
                    Run run = spacedRun(ist, last, value, list, tokens, unmatchedAt, t);
                    if (run != null) {
                        for (int i : run.indexes()) runs.put(i, run);
                        continue;
                    }
                }
                for (int r = t; r < tokens.size() && unmatchedAt[r] >= 0 && !isOptionWord(tokens.get(r)); r++) {
                    // a word that is no item of the list is not one more of them: --prio A stray
                    if (!itemFits(def, list, tokens.get(r), mode)) break;
                    indexes.add(unmatchedAt[r]);
                    words.add(tokens.get(r));
                }
                if (indexes.isEmpty()) continue;
                List<String> values = givenValues(def, list, given, mode);
                boolean doubt = anyMissing || occurrences(def, op, list, argv) > 1
                        || words.stream().anyMatch(w -> values.contains(w) || optionLike(def, op, w));
                // an invalid value is reported on its own and not copied into the hint: -d src lib=off (round-9)
                List<String> shown = new ArrayList<>();
                if (itemFits(def, list, value, mode)) shown.add(value);
                shown.addAll(words);
                for (int i : indexes)
                    runs.put(i, new Run(indexes, doubt ? null : severalHint(list, shown), true));
                continue;
            }
            ParameterType resolved = resolvedOrNull(def, valueType(option));
            if (!(resolved instanceof StringType st)) continue;
            if (!st.enumValues().isEmpty()) {
                // --pinned not pinned: the value and the words after it are exactly one of the enum's values, which
                // has spaces; the hint is then right, whatever else is on the line (round-17 feedback); in any case
                // where the enum allows it, or a synonym (round-18 feedback)
                Run run = spacedRun(st, value, value, option, tokens, unmatchedAt, t);
                if (run != null) for (int i : run.indexes()) runs.put(i, run);
                continue;
            }
            // a free-text option's value: the words up to the next option may be the rest of it, or meant for another
            // option; no hint for them, and none on the line (round-22 feedback: the note "a value with spaces must
            // be quoted as one word" was followed into wrong writes, bcard set -i X -k prio B → --key 'prio B', -v B
            // meant; rounds 16 and 17 had found the option hints there wrong, --text hi now → --priority now)
            for (int r = t; r < tokens.size() && unmatchedAt[r] >= 0 && !isOptionWord(tokens.get(r)); r++)
                indexes.add(unmatchedAt[r]);
            for (int i : indexes) runs.put(i, new Run(indexes, null, true));
        }
        return runs;
    }

    /**
     * The run of the words from {@code tokens[t]} on that make one of an enum's values with {@code last}, the value (or,
     * for a list that splits, its last item) before them, told {@code --pinned 'not pinned'}; the longest such, its
     * value or a synonym of one, in any case where the enum allows it. Null where the words make none.
     */
    private static @Nullable Run spacedRun(StringType st, String last, String value, Parameter option,
                                           List<String> tokens, int[] unmatchedAt, int t) {
        List<Integer> indexes = new ArrayList<>();
        List<String> words = new ArrayList<>();
        for (int r = t; r < tokens.size() && unmatchedAt[r] >= 0 && !isOptionWord(tokens.get(r)); r++) {
            indexes.add(unmatchedAt[r]);
            words.add(tokens.get(r));
        }
        for (int k = words.size(); k >= 1; k--) {
            String rest = String.join(" ", words.subList(0, k));
            if (Enums.canonical(st, last + " " + rest) == null) continue;
            return new Run(List.copyOf(indexes.subList(0, k)), QUOTE_NOTE + ": --" + option.name() + " "
                    + shellWord(value + " " + rest), true, ArgumentValidator.keyOf(option));
        }
        return null;
    }

    /**
     * How to give a switch for the yes or no typed as its value ({@code --delete no}, {@code --json=off}): for a no,
     * {@code give --delete=false, or leave it out} ({@code give --x=false} alone where the switch is on by default);
     * for a yes, {@code give --delete}; for another word both forms. Decided 2026-12-12 (round-23 feedback): {@code give
     * --json or --json=false} for {@code --json off} named first the form that was not meant.
     */
    static String switchForm(String name, String word, boolean onByDefault) {
        String lower = word.strip().toLowerCase(java.util.Locale.ROOT);
        boolean no = lower.equals("false") || NO_WORDS.contains(lower);
        boolean yes = lower.equals("true") || YES_NO.contains(lower) && !no;
        if (no) return "give " + name + "=false" + (onByDefault ? "" : ", or leave it out");
        if (yes) return "give " + name;
        return "give " + name + " or " + name + "=false";
    }

    /** Whether a switch is on where it is not given: its default is true. */
    private static boolean onByDefault(ApiDefinition def, Parameter p) {
        Object dflt = Arguments.defaultOf(def, p);
        return dflt instanceof Boolean b ? b : dflt != null && "true".equalsIgnoreCase(dflt.toString());
    }

    /** Whether an option is a switch: a flag, or a single boolean option. */
    private static boolean isSwitch(ApiDefinition def, @Nullable Parameter p) {
        return p instanceof Flag || p instanceof SingleParam sp && resolvedOrNull(def, sp.type()) instanceof BooleanType;
    }

    /** The operation's options by their names on the command line, {@code --root} and {@code -r}. */
    private static Map<String, Parameter> byName(ApiDefinition def, Operation op) {
        Map<String, Parameter> byName = new HashMap<>();
        for (Parameter p : def.paramsOf(op)) {
            if (p instanceof PositionalParam) continue;
            byName.put("--" + p.name(), p);
            if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && np.shortAlias() != null)
                byName.put("-" + np.shortAlias(), p);
        }
        return byName;
    }

    /**
     * Which of the tokens after the command's name are the arguments picocli could not match: for each token, its
     * index in {@code unmatched}, or -1. In order, skipping the values of known options.
     */
    private static int[] unmatchedAt(ApiDefinition def, Operation op, List<String> unmatched, List<String> tokens) {
        Map<String, Parameter> byName = byName(def, op);
        int[] unmatchedAt = new int[tokens.size()];
        java.util.Arrays.fill(unmatchedAt, -1);
        int u = 0;
        for (int t = 0; t < tokens.size() && u < unmatched.size(); t++) {
            Parameter before = t > 0 ? byName.get(tokens.get(t - 1)) : null;
            boolean valueOfKnown = before != null && !(before instanceof Flag)
                    && !(before instanceof SingleParam sp && def.resolve(sp.type()) instanceof BooleanType);
            if (valueOfKnown && !isOptionWord(tokens.get(t))) continue;   // picocli took it as that option's value
            if (tokens.get(t).equals(unmatched.get(u))) unmatchedAt[t] = u++;
        }
        return unmatchedAt;
    }

    /**
     * The whole command line as the hint for several surplus words tells it: the application's name, the words the
     * user typed, the surplus words the hint places ({@code placed}, indexes in {@code unmatched}) replaced, where the
     * first of them was, by {@code options}: {@code adir findFiles -r T --query Invoice --limit 5}. Decided 2026-12-11
     * (round-14 feedback): the hint was the options alone, which an agent took for the whole line and ran without the
     * options it had given.
     */
    private static @Nullable String correctedLine(ApiDefinition def, Operation op, List<String> unmatched,
                                        java.util.Set<Integer> placed, List<String> argv, String command,
                                        String options) {
        int from = Math.max(0, Math.min(argv.indexOf(command) + 1, argv.size()));
        int[] at = unmatchedAt(def, op, unmatched, argv.subList(from, argv.size()));
        int dashes = argv.subList(from, argv.size()).indexOf("--");
        if (dashes >= 0) dashes += from;
        StringBuilder line = new StringBuilder(def.name());
        boolean inserted = false;
        for (int t = 0; t < argv.size(); t++) {
            int u = t < from ? -1 : at[t - from];
            // the "--" the user typed: the options after it would be values (send_message -- --target bob …); left
            // out, and no line where a word after it stays (round-15 feedback)
            if (t == dashes) continue;
            if (dashes >= 0 && t > dashes && !(u >= 0 && placed.contains(u))) return null;
            if (u >= 0 && placed.contains(u)) {
                if (!inserted) line.append(' ').append(options);
                inserted = true;
                continue;
            }
            line.append(' ').append(shellWord(argv.get(t)));
        }
        if (!inserted) line.append(' ').append(options);
        return line.toString();
    }

    /**
     * Why a command has no {@code --format} (or {@code --json}) where one is given: {@code the result has one format,
     * markdown, so there is no --format option}, or {@code report has no result, …}; null for any other option, and
     * where the command has it. As MCP says of its {@code format} argument (round-7 feedback).
     */
    static @Nullable String noFormatOption(ApiDefinition def, Operation op, String option) {
        boolean format = option.equals("--format") || option.equals("--output-format");
        boolean json = option.equals("--json") || option.equals("--output-json");
        if (!format && !json) return null;
        if (def.paramsOf(op).stream().anyMatch(p -> ("--" + p.name()).equals(option))) return null;
        if (op.result() == null) return op.name() + " has no result, so there is no " + option + " option";
        List<ResultFormat> formats = cliFormats(op.result());
        if (formats.size() >= 2) return null;
        return "the result has one format, " + formats.get(0).name() + ", so there is no " + option + " option";
    }

    /**
     * A list's separator in words, for help and messages: {@code commas} for {@code ","}, {@code semicolons},
     * {@code spaces}, else the separator quoted, {@code "|"}. Decided 2026-12-11 (round-8 feedback); before, the bare
     * separator, which read {@code separate them with ,.}.
     */
    static String separatorWords(String separator) {
        return switch (separator) {
            case "," -> "commas";
            case ";" -> "semicolons";
            case " " -> "spaces";
            case ":" -> "colons";
            default -> ArgumentValidator.show(separator);
        };
    }

    private static boolean isNumber(String token) {
        try {
            Double.parseDouble(token);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * {@code UNKNOWN_OPERATION} for {@code name}, which is no command of {@code spec}, with similar names. A whole
     * command line passed as one word, {@code bcard "issues -r"}, is not told a similar name ({@code did you mean
     * issues?}, which drops the options): where its first word is a command, {@code the command and its options are
     * separate words: bcard issues -r}, else nothing. Decided 2026-12-12 (round-22 feedback).
     */
    private int unknownCommand(CommandSpec spec, String name) {
        String message;
        String[] words = name.strip().split("\\s+");
        if (words.length > 1) {
            message = "Unknown operation " + ArgumentValidator.show(name);
            if (spec.subcommands().containsKey(words[0])) {
                StringBuilder line = new StringBuilder(spec.qualifiedName(" "));
                for (String w : words) line.append(' ').append(shellWord(w));
                message += "; the command and its options are separate words: " + line;
            }
        } else message = Suggestions.unknownOperation(name, spec.subcommands().keySet());
        int exit = fail(executor.resolveError(null, ModelBuilder.error(StandardErrors.UNKNOWN_OPERATION.code(),
                message).build()));
        tryHelp(spec);
        return exit;
    }

    /**
     * {@code UNKNOWN_OPERATION} where the command line asks for help ({@code --help}, {@code -h}, {@code --version},
     * {@code -V}) after a word that is no command: {@code xweb setColr --help} printed the root's help and exited 0,
     * since picocli does not report unmatched words when help is asked for, so that a script or an agent took the typo
     * for success. Null where the words before the first option are commands (and groups) that exist, or where help is
     * not asked for (picocli reports the word itself then). Decided 2026-12-11 (round-10 feedback). The help options
     * themselves are passed over, so that {@code xweb --help nosuch} is the same error (round-11 feedback).
     */
    private @Nullable Integer unknownCommandBeforeHelp(CommandSpec root, String[] args) {
        boolean help = false;
        for (String a : args) help |= isHelpOption(a);
        if (!help) return null;
        CommandSpec spec = root;
        for (String a : args) {
            if (isHelpOption(a)) continue;
            if (a.startsWith("-")) return null;
            CommandLine sub = spec.subcommands().get(a);
            if (sub == null) return spec.subcommands().isEmpty() ? null : unknownCommand(spec, a);
            spec = sub.getCommandSpec();
        }
        return null;
    }

    /**
     * {@code BAD_ARGUMENT} where a command has a parameter named {@code h} (or {@code V}) and {@code -h} ({@code -V})
     * is on its command line with other words: {@code -h} is help, so that xweb's {@code place R n1 … -w 3 -h 4}
     * printed the help and exited 0 without placing anything. Now it is {@code -h is help here; the option h is --h:
     * --h 4}; with no value after it, {@code place -r T -h}, {@code -h shows help and takes no other words: xweb place
     * -h; the option h is --h <number>} (round-18 feedback). {@code -h} alone, or with the command's name only, is
     * still help. Null where there is no such clash.
     * Decided 2026-12-12 (round-16 feedback). Rejected: leaving {@code -h} out of such commands, which makes help
     * differ between commands; a warning at {@code build()}, which every run of the application would print.
     * <p>
     * Likewise where the command has the short option {@code -H} (for {@code -h}) or {@code -v} (for {@code -V}):
     * {@code searchItems -r T -q x -h java} printed the help and exited 0, {@code -H} ({@code --hideTypes}) meant; now
     * {@code -h shows help and takes no other words; did you mean -H (--hideTypes)?}. Decided 2026-12-12 (round-17
     * feedback). Only where a word that is no option follows {@code -h} directly: {@code searchItems -r T -q Invoice
     * -h}, help asked for at the end, is help (round-18 feedback).
     * <p>
     * Decided 2026-12-12 (round-19 feedback), since a command line that ends in exit 0 without doing what was typed is
     * a functional fault:
     * <ul>
     *   <li>{@code -V} or {@code --version} with any other word, on any command, group or the root, is {@code -V shows
     *       the version and takes no other words: bcard -V} ({@code set -i X -k prio -V} printed the version and set
     *       nothing); {@code ; did you mean -v (--value)?} only where the command has {@code -v} and that option is not
     *       given and takes the word after {@code -V}, or is a switch where no word follows ({@link #versionHint});</li>
     *   <li>{@code -h} or {@code --help} followed directly by a word that is no option, and {@code --help=java}, on
     *       every command, is {@code -h shows help and takes no other words: cardui layout -h}; {@code -H (--x)} is
     *       named only where nothing else takes the word ({@link #helpHint}); a trailing {@code -h}, or one before an
     *       option, is help;</li>
     *   <li>a word such as {@code -depth}, where {@code -d} is a short option, that spells an option's name after its
     *       dash is {@code -depth: did you mean --depth?} ({@link #spelledOption}).</li>
     * </ul>
     * Words after a typed {@code --} are values, not options. Since round 20 the {@code -h} and {@code -V} rules are
     * one check, {@link #helpOrVersionWithWords}, shared with extra commands and {@code help <command>}.
     */
    private @Nullable Integer helpOptionClash(ApiDefinition def, CommandSpec root, Map<CommandSpec, Command> commands,
                                              String[] args) {
        CommandSpec spec = root;
        int i = 0;
        while (i < args.length && !args[i].startsWith("-")) {
            CommandLine sub = spec.subcommands().get(args[i]);
            if (sub == null) break;
            spec = sub.getCommandSpec();
            i++;
        }
        Command command = commands.get(spec);
        List<String> rest = List.of(args).subList(i, args.length);
        // the words before a typed "--", after which -h and -V are values
        int dashes = rest.indexOf("--");
        List<String> options = dashes < 0 ? rest : rest.subList(0, dashes);
        if (command != null) {
            for (String letter : List.of("h", "V")) {
                // -h, and since round 20 -h2 and -h=2, where the option h is --h
                int at = -1;
                String value = null;
                for (int t = 0; t < options.size() && at < 0; t++) {
                    String typed = options.get(t);
                    if (typed.equals("-" + letter)) {
                        if (rest.size() < 2) break;
                        at = t;
                        value = t + 1 < options.size() && !isOptionWord(options.get(t + 1)) ? options.get(t + 1)
                                : null;
                    } else if (typed.startsWith("-" + letter) && !typed.startsWith("--") && typed.length() > 2) {
                        String attached = typed.substring(2).startsWith("=") ? typed.substring(3) : typed.substring(2);
                        if (!isNumber(attached)) continue;
                        at = t;
                        value = attached;
                    }
                }
                Parameter named = at < 0 ? null : def.paramsOf(command.op()).stream()
                        .filter(p -> !(p instanceof PositionalParam) && p.name().equals(letter)).findFirst().orElse(null);
                if (named == null) continue;
                String shows = letter.equals("h") ? "help" : "the version";
                // place -r T -h, nothing after it: the round-17 form, with the command's own -h and the option's label
                // (round-18 feedback)
                ParameterType resolved = isSwitch(def, named) ? null : resolvedOrNull(def, valueType(named));
                String option = "--" + letter + (isSwitch(def, named) ? "" : " " + (resolved == null ? "<value>"
                        : label(named.name(), resolved, named instanceof ListParam lp && lp.split() != null)));
                int exit = fail(def, command.op(), StandardErrors.BAD_ARGUMENT, value != null
                        ? "-" + letter + " is " + shows + " here; the option " + letter + " is --" + letter + ": --"
                                + letter + " " + shellWord(value)
                        : "-" + letter + " shows " + shows + " and takes no other words: " + spec.qualifiedName() + " -"
                                + letter + "; the option " + letter + " is " + option);
                tryHelp(spec);
                return exit;
            }
        }
        // -V and -h with other words, on the root, a group or a command: one check, as for an extra command and help
        // <command> (round-20 feedback; rounds 17 to 19 checked some spellings, here and there)
        Integer misuse = helpOrVersionWithWords(def, List.of(args).subList(0, i), command == null ? null : command.op(),
                command == null, rest);
        if (misuse != null) return misuse;
        if (command == null) return null;
        // cards -i r -depth 2, where -d is --depth: picocli read -d with the value "epth" (round-19 feedback); -lim 5
        // and -dee likewise (round 20)
        for (String typed : options) {
            String spelled = spelledOption(def, command.op(), typed);
            if (spelled == null) continue;
            int exit = fail(def, command.op(), StandardErrors.BAD_ARGUMENT, typed + ": " + spelled);
            tryHelp(spec);
            return exit;
        }
        return null;
    }

    /**
     * For a word such as {@code -depth}, which picocli reads as the short option {@code -d} with the value {@code
     * epth}: what it is told after {@code -depth: }, or null for any other word.
     * <ul>
     *   <li>{@code did you mean --depth?} where it spells an option's name after its one dash (round 19);</li>
     *   <li>where picocli's reading cannot be meant, since the short option does not take the rest ({@code -lim 5}
     *       where {@code -l} is the number {@code --limit}, {@code -dee} where {@code -d} is the switch {@code --deep}
     *       and {@code -e} no switch): {@code did you mean --limit?} where the rest is similar to an option's name, as
     *       {@code --lim} is; else, for a switch, the word as an unknown option ({@code -dee} was told {@code -ee}).
     *       Decided 2026-12-12 (round-20 feedback).</li>
     * </ul>
     * A value picocli reads as the option's ({@code -d2}, {@code -ifoo}) is no such word.
     */
    private static @Nullable String spelledOption(ApiDefinition def, Operation op, String typed) {
        if (!typed.matches("-[A-Za-z0-9][^-=][^=]*")) return null;
        String rest = typed.substring(1);
        Parameter clustered = null;
        for (Parameter p : def.paramsOf(op))
            if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && !(p instanceof PositionalParam)
                    && typed.substring(1, 2).equals(np.shortAlias())) clustered = p;
        if (clustered == null) return null;
        for (Parameter p : def.paramsOf(op))
            if (!(p instanceof PositionalParam) && p.name().equals(rest)) return "did you mean --" + p.name() + "?";
        for (String r : runnerOptions(def, op)) if (r.equals("--" + rest)) return "did you mean " + r + "?";
        // what picocli reads: the option with the rest as its value, or a cluster of switches
        String attached = typed.substring(2);
        if (isSwitch(def, clustered)) {
            java.util.Set<String> switches = switchAliases(def, op);
            boolean cluster = true;
            for (char c : attached.toCharArray()) cluster &= switches.contains(String.valueOf(c));
            if (cluster || isYesOrNo(attached)) return null;
        } else if (fitsWord(def, clustered, attached, Validation.LENIENT)) return null;
        List<String> known = new ArrayList<>();
        for (Parameter p : def.paramsOf(op)) if (!(p instanceof PositionalParam)) known.add("--" + p.name());
        known.addAll(runnerOptions(def, op));
        List<String> similar = Suggestions.similar(rest, known);
        if (!similar.isEmpty()) return "did you mean " + String.join(", ", similar) + "?";
        return isSwitch(def, clustered) ? ArgumentValidator.unknownMessage(op.name(), typed, known, "options", true,
                List.of()) : null;
    }

    /** The short aliases of the operation's switches, {@code d} for {@code -d}. */
    private static java.util.Set<String> switchAliases(ApiDefinition def, @Nullable Operation op) {
        java.util.Set<String> aliases = new java.util.HashSet<>();
        if (op == null) return aliases;
        for (Parameter p : def.paramsOf(op))
            if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && np.shortAlias() != null
                    && isSwitch(def, p)) aliases.add(np.shortAlias());
        return aliases;
    }

    /**
     * A word that asks for help or the version, in any spelling: {@code -h}, {@code --help}, {@code -V}, {@code
     * --version} ({@code plain}), and {@code -h=x}, {@code --help=x}, {@code -V=x}, {@code --version=x}, and a cluster
     * of short options in which picocli reads {@code h} or {@code V} ({@code -hq}, {@code -Vo}, {@code -hV}, {@code -h2},
     * {@code -dh} where {@code -d} is a switch), which are help or the version with other words.
     */
    private record HelpWord(int at, String typed, boolean version, boolean plain) {
        /** How the message names it: {@code -h}, {@code --help}, {@code -V} or {@code --version}. */
        String name() {
            boolean longForm = typed.startsWith("--");
            return version ? (longForm ? "--version" : "-V") : (longForm ? "--help" : "-h");
        }

        /** The value given with {@code =}, or null. */
        @Nullable String value() {
            int eq = typed.indexOf('=');
            return eq < 0 ? null : typed.substring(eq + 1);
        }
    }

    /** {@code typed} as a {@link HelpWord}, or null; {@code switches}: the short aliases a cluster may have before it. */
    private static @Nullable HelpWord helpWord(int at, String typed, java.util.Set<String> switches) {
        switch (typed) {
            case "-h", "--help" -> { return new HelpWord(at, typed, false, true); }
            case "-V", "--version" -> { return new HelpWord(at, typed, true, true); }
            default -> { }
        }
        if (typed.startsWith("--help=")) return new HelpWord(at, typed, false, false);
        if (typed.startsWith("--version=")) return new HelpWord(at, typed, true, false);
        if (!typed.startsWith("-") || typed.startsWith("--") || typed.length() < 3) return null;
        for (int i = 1; i < typed.length(); i++) {
            char c = typed.charAt(i);
            if (c == 'h') return new HelpWord(at, typed, false, false);
            if (c == 'V') return new HelpWord(at, typed, true, false);
            if (!switches.contains(String.valueOf(c))) return null;
        }
        return null;
    }

    /**
     * Whether a help or version word is misused, and if so reports it: {@code BAD_ARGUMENT}, {@code -h shows help and
     * takes no other words: kbt search -h} or {@code -V shows the version and takes no other words: kbt -V}, and the
     * {@code Try} line. Decided 2026-12-12 (round-20 feedback): a command line must never exit 0 without doing what was
     * typed, so help and the version are given only where they are all that was asked. One rule, the same on the root,
     * a group, an operation, {@code help <command>} and an extra command, with or without a handler:
     * <ol>
     *   <li>No help or version word before a typed {@code --}: nothing to say. A word right after an option that takes
     *       a value is not one ({@code search -q -h}, {@code -q -V}: {@code --q: needs a value}).</li>
     *   <li>{@code -h}, {@code --help}, {@code -V} or {@code --version} alone: help, the version.</li>
     *   <li>{@code -h} or {@code --help} last, or right before another option ({@code search -q ana -h}): help, the
     *       habit of looking up a command half typed.</li>
     *   <li>On the root or a group, {@code -h <command>}: that command's help (handled before, as {@code help
     *       <command>}; see {@link #helpBeforeCommand}).</li>
     *   <li>Anything else: misused. Every {@code -V} with another word, every {@code -h=x}, {@code --help=x}, {@code
     *       -V=x}, {@code --version=x}, and every cluster with {@code h} or {@code V} ({@code -hq ana}, {@code -Vo
     *       failed}, {@code -hV}, {@code -h5}), and {@code -h} followed by a word that is no option.</li>
     * </ol>
     * The hints of rounds 17 to 19 are kept: {@code -H (--hideTypes)} for {@code -h java} and {@code -v (--value)} for
     * {@code -V B} where only that option fits; none for a cluster, or a yes or a no after {@code =}.
     *
     * @param path         the command's words after the application's name; empty for the root
     * @param op           the operation, null for the root, a group or an extra command
     * @param takesCommand whether the path is the root or a group, after which {@code -h <command>} is help
     * @param words        the words after the path
     * @return the exit code of the error reported; null where help and version are not misused
     */
    private @Nullable Integer helpOrVersionWithWords(ApiDefinition def, List<String> path, @Nullable Operation op,
                                                     boolean takesCommand, List<String> words) {
        Misuse misuse = helpMisuse(def, path, op, takesCommand, words);
        if (misuse == null) return null;
        if (op == null) return usageError(misuse.command(), misuse.message());
        int exit = fail(def, op, StandardErrors.BAD_ARGUMENT, misuse.message());
        tryLine("Try '" + def.name() + " " + misuse.command() + " --help' for more information.");
        return exit;
    }

    /** A misused help or version word: the message, and the command whose {@code Try} line follows (null: the root). */
    private record Misuse(String message, @Nullable String command) {}

    /** The options of an operation that take a value, by their names on the command line, the runner's too. */
    private static java.util.Set<String> valueOptions(ApiDefinition def, @Nullable Operation op) {
        java.util.Set<String> valueOptions = new java.util.HashSet<>();
        if (op != null) {
            byName(def, op).forEach((name, p) -> {
                if (!isSwitch(def, p)) valueOptions.add(name);
            });
            if (!runnerOptions(def, op).isEmpty()) valueOptions.add(formatOption(def, op));
        }
        return valueOptions;
    }

    /** {@link #helpOrVersionWithWords}'s decision, without reporting it; null where nothing is misused. */
    private @Nullable Misuse helpMisuse(ApiDefinition def, List<String> path, @Nullable Operation op,
                                        boolean takesCommand, List<String> typedWords) {
        List<String> words = onceHelp(typedWords);
        int dashes = words.indexOf("--");
        List<String> options = dashes < 0 ? words : words.subList(0, dashes);
        java.util.Set<String> switches = switchAliases(def, op);
        java.util.Set<String> valueOptions = valueOptions(def, op);
        List<HelpWord> found = new ArrayList<>();
        for (int at = 0; at < options.size(); at++) {
            if (at > 0 && valueOptions.contains(options.get(at - 1))) continue;
            HelpWord w = helpWord(at, options.get(at), switches);
            if (w != null) found.add(w);
        }
        if (found.isEmpty()) return null;
        HelpWord first = found.get(0);
        if (found.size() == 1 && first.plain()) {
            if (words.size() == 1) return null;
            if (!first.version()) {
                int next = first.at() + 1;
                if (next == words.size() || isOptionWord(words.get(next)) && !words.get(next).equals("--"))
                    return null;
                if (takesCommand && first.at() == 0
                        && words.stream().skip(1).noneMatch(UniApiCliRunner::isOptionWord)) return null;
            }
        }
        String command = path.isEmpty() ? null : String.join(" ", path);
        // -help, one dash: --help meant, as -version is told --version; where --help in its place would be help
        // (round-21 feedback; it was "-h shows help and takes no other words")
        if (first.typed().equals("-help")) {
            List<String> fixed = new ArrayList<>(words);
            fixed.set(first.at(), "--help");
            if (helpMisuse(def, path, op, takesCommand, fixed) == null)
                return new Misuse("-help: did you mean --help?", command);
        }
        String name = first.name();
        // merge --version=people.kbase.cj.json=x where --versions takes it: that option meant (round-28 feedback)
        String similar = similarOptionHint(def, op, first, options);
        if (similar != null) return new Misuse(name + ": did you mean " + similar + "?", command);
        String hint = null;
        if (op != null && first.plain() || op != null && first.value() != null && !isYesOrNo(first.value())) {
            if (first.version()) hint = versionHint(def, op, options, first.at());
            else {
                String word = first.value() != null ? first.value()
                        : first.at() + 1 < options.size() && !isOptionWord(options.get(first.at() + 1))
                        ? options.get(first.at() + 1) : null;
                if (word != null) hint = helpHint(def, op, word, words);
            }
        }
        String named = String.join("", namedCommand(def, path, takesCommand, words)).trim().replaceAll(" +", " ");
        String asked = first.version() ? def.name() + " " + name : def.name() + " " + named + " " + name;
        String message = name + (first.version() ? " shows the version" : " shows help") + " and takes no other words: "
                + asked.replaceAll(" +", " ") + (hint == null ? "" : "; did you mean " + hint + "?");
        // the Try line names the command the message names: --help=false listDir -p T, Try 'adir listDir --help'
        // (round-21 feedback; it was the root's)
        if (!first.version() && !named.isEmpty()) command = named;
        return new Misuse(message, command);
    }

    /**
     * The option {@code --version} or {@code --help} with a value ({@code --version=x}, {@code --version x}) was
     * typed for: the one option of the operation whose name is similar ({@code --versions}), where it takes that value
     * and, unless a list, is not given; null otherwise. kbt's {@code merge … --version=people.kbase.cj.json=x} was told
     * {@code --version shows the version and takes no other words: kbt --version}. Decided 2026-12-12 (round-28
     * feedback).
     */
    private static @Nullable String similarOptionHint(ApiDefinition def, @Nullable Operation op, HelpWord first,
                                                      List<String> options) {
        if (op == null || !first.typed().startsWith("--")) return null;
        String value = first.value() != null ? first.value()
                : first.at() + 1 < options.size() && !isOptionWord(options.get(first.at() + 1))
                ? options.get(first.at() + 1) : null;
        if (value == null) return null;
        Map<String, Parameter> named = new LinkedHashMap<>();
        for (Parameter p : def.paramsOf(op)) if (!(p instanceof PositionalParam)) named.put("--" + p.name(), p);
        List<String> similar = Suggestions.similar(first.name(), named.keySet());
        if (similar.size() != 1) return null;
        Parameter p = named.get(similar.get(0));
        if (!(p instanceof ListParam) && given(def, op, p, options)) return null;
        return takes(def, p, value) ? similar.get(0) : null;
    }

    /**
     * The command whose help a misused {@code -h} names: the path, and on the root or a group the commands the words
     * name after it, help words passed over ({@code --help=false listDir -p T} names {@code listDir}); each followed by
     * a space.
     */
    private List<String> namedCommand(ApiDefinition def, List<String> path, boolean takesCommand, List<String> words) {
        List<String> named = new ArrayList<>();
        for (String p : path) named.add(p + " ");
        if (!takesCommand) return named;
        List<Operation> operations = def.operations();
        List<OperationGroup> groups = def.groups();
        for (String p : path) {
            OperationGroup g = groups.stream().filter(x -> x.name().equals(p)).findFirst().orElse(null);
            if (g == null) return named;
            operations = g.operations();
            groups = g.nested();
        }
        for (String word : words) {
            if (helpWord(0, word, java.util.Set.of()) != null) continue;
            if (isOptionWord(word)) break;
            OperationGroup g = groups.stream().filter(x -> x.name().equals(word)).findFirst().orElse(null);
            if (g != null) {
                named.add(word + " ");
                operations = g.operations();
                groups = g.nested();
                continue;
            }
            if (operations.stream().anyMatch(o -> o.name().equals(word))
                    || named.isEmpty() && extraCommands.containsKey(word)) named.add(word + " ");
            break;
        }
        return named;
    }

    /**
     * {@code -h <command>} and {@code --help <command>} on the root or a group, as {@code help <command>}: {@code adir
     * -h listDir} printed the root's help, exit 0, and {@code -h nosuch} was an error. The words after {@code -h} must
     * all be words, not options; {@code -h listDir -p T} is help with other words. Decided 2026-12-12 (round-20
     * feedback).
     */
    private String[] helpBeforeCommand(ApiDefinition def, java.util.Set<String> apiNames, String[] args) {
        List<OperationGroup> groups = def.groups();
        int i = 0;
        while (i < args.length) {
            String word = args[i];
            OperationGroup g = groups.stream().filter(x -> x.name().equals(word)).findFirst().orElse(null);
            if (g == null) break;
            groups = g.nested();
            i++;
        }
        if (i + 1 >= args.length || !(args[i].equals("-h") || args[i].equals("--help"))) return args;
        List<String> after = List.of(args).subList(i + 1, args.length);
        boolean helpCommand = !apiNames.contains(HELP) && !extraCommands.containsKey(HELP);
        // -h listDir -p T: as help listDir -p T, "-p": is not expected; help takes the name of a command only (round-21
        // feedback; it was -h shows help and takes no other words, with the root's Try line)
        if (after.stream().anyMatch(UniApiCliRunner::isOptionWord)
                && (!helpCommand || isOptionWord(after.get(0)) || after.get(0).equals("--"))) return args;
        List<String> line = new ArrayList<>(List.of(args).subList(0, i));
        line.addAll(after);
        if (helpCommand) line.add(0, HELP);
        else line.add("--help");
        return line.toArray(String[]::new);
    }

    /**
     * The help and version words after {@code help}: {@code help search -V}, {@code help search -hq} are {@link
     * #helpOrVersionWithWords misused}; {@code help search -h} is help. Null where none is misused.
     */
    private @Nullable Integer helpWordsAfterHelp(ApiDefinition def, java.util.Set<String> apiNames, List<String> rest) {
        int dashes = rest.indexOf("--");
        List<String> options = dashes < 0 ? rest : rest.subList(0, dashes);
        for (int at = 0; at < options.size(); at++) {
            HelpWord w = helpWord(at, options.get(at), java.util.Set.of());
            if (w == null || w.plain() && !w.version()) continue;
            if (w.version()) return versionWithWords(def, null, w.typed());
            return helpOrVersionWithWords(def, List.of(), null, true, rest);
        }
        return null;
    }

    /**
     * Whether {@code args}, the words after {@code command}, use {@code -h} or {@code -V} with other words, as the CLI
     * decides it for its own commands, and if so reports it as it does ({@code Error [BAD_ARGUMENT]: -h shows help and
     * takes no other words: xweb serve -h}, the {@code Try} line) and returns {@code BAD_ARGUMENT}'s exit code; empty
     * where they do not, and help or the version alone ({@code serve -h}, {@code serve --port 1 -h}, {@code -V}) or no
     * help word is asked for. For an application that parses an extra command itself before it calls {@link
     * #run(String...)}: {@code runner.helpOrVersionMisuse("serve", rest).ifPresent(System::exit)}. For the root,
     * {@code help -h <command>} is {@code help <command>}, as in {@code run} (round 22). A handler given to
     * {@link #extraCommand(String, String, ExtraCommandHandler)} need not call it; {@code run} does before it calls the
     * handler. See {@link #helpOrVersionWithWords} for the rule. Decided 2026-12-12 (round-20 feedback).
     *
     * @param command an operation, a group (with its path: {@code "registered list"}), an extra command, or null for
     *                the root
     * @return the exit code, where it reported an error
     */
    public java.util.Optional<Integer> helpOrVersionMisuse(@Nullable String command, List<String> args) {
        ApiDefinition def = executor.definition();
        List<String> path = command == null || command.isBlank() ? List.of()
                : List.of(command.trim().split("\\s+"));
        // help -h layout: layout's help, as run gives it (round-22 feedback)
        if (path.isEmpty()) {
            java.util.Set<String> apiNames = new java.util.HashSet<>();
            def.operations().forEach(o -> apiNames.add(o.name()));
            def.groups().forEach(g -> apiNames.add(g.name()));
            args = helpDashHCommand(apiNames, onceHelp(List.copyOf(args)));
        }
        Operation op = null;
        boolean takesCommand = true;
        List<Operation> operations = def.operations();
        List<OperationGroup> groups = def.groups();
        for (String word : path) {
            OperationGroup g = groups.stream().filter(x -> x.name().equals(word)).findFirst().orElse(null);
            if (g != null) {
                operations = g.operations();
                groups = g.nested();
                continue;
            }
            op = operations.stream().filter(o -> o.name().equals(word)).findFirst().orElse(null);
            takesCommand = false;
            break;
        }
        return java.util.Optional.ofNullable(helpOrVersionWithWords(def, path, op, takesCommand, List.copyOf(args)));
    }

    /** {@code -V shows the version and takes no other words: bcard -V}, as typed. */
    private static String versionMessage(ApiDefinition def, String typed) {
        String name = typed.startsWith("--version") ? "--version" : "-V";
        return name + " shows the version and takes no other words: " + def.name() + " " + name;
    }

    /**
     * {@link #versionMessage} for {@code help set -V} and an extra command's {@code serve --port 1 -V}: version and
     * other words at once, {@code BAD_ARGUMENT}. Decided 2026-12-12 (round-19 feedback): {@code help <cmd> -V} is an
     * error, as {@code <cmd> -V} with any other word is; {@code help} is a word.
     *
     * @param command null for the root
     */
    private int versionWithWords(ApiDefinition def, @Nullable String command, String typed) {
        return usageError(command, versionMessage(def, typed));
    }

    /**
     * {@code -v (--value)} for {@code -V} where the command has {@code -v}: only where that option is not given and
     * takes the word after {@code -V}, or is a switch where no word follows; null otherwise (round-19 feedback).
     */
    private static @Nullable String versionHint(ApiDefinition def, Operation op, List<String> options, int at) {
        String typed = options.get(at);
        String value = typed.contains("=") ? typed.substring(typed.indexOf('=') + 1)
                : at + 1 < options.size() && !isOptionWord(options.get(at + 1)) ? options.get(at + 1) : null;
        for (Parameter p : def.paramsOf(op)) {
            if (!(p instanceof com.calpano.uniapi.model.param.NamedParameter np) || p instanceof PositionalParam
                    || !"v".equals(np.shortAlias())) continue;
            if (given(def, op, p, options) || !takes(def, p, value)) return null;
            return "-v (--" + p.name() + ")";
        }
        return null;
    }

    /**
     * {@code -H (--hideTypes)} for {@code -h java} where the command has {@code -H}: only where that option is not
     * given, takes the word, and no other option not given takes it too, nor a positional; null otherwise:
     * {@code graphView -r T -h 20} names nothing, {@code --limit} takes 20 (round-19 feedback).
     */
    private static @Nullable String helpHint(ApiDefinition def, Operation op, String word, List<String> argv) {
        Parameter variant = null;
        for (Parameter p : def.paramsOf(op))
            if (p instanceof com.calpano.uniapi.model.param.NamedParameter np && !(p instanceof PositionalParam)
                    && "H".equals(np.shortAlias())) variant = p;
        if (variant == null || given(def, op, variant, argv) || !takes(def, variant, word)) return null;
        for (Parameter p : def.paramsOf(op)) {
            if (p == variant) continue;
            if (p instanceof PositionalParam) return null;
            if (!given(def, op, p, argv) && takes(def, p, word)) return null;
        }
        for (String r : runnerOptions(def, op)) {
            if (argv.stream().anyMatch(t -> t.equals(r) || t.startsWith(r + "="))) continue;
            if (r.equals(jsonOption(def, op)) ? isYesOrNo(word) : isFormatName(def, op, word)) return null;
        }
        return "-H (--" + variant.name() + ")";
    }

    private static boolean isHelpOption(String a) {
        return a.equals("--help") || a.equals("-h") || a.equals("--version") || a.equals("-V");
    }

    /** The options every command has besides its parameters, which an unknown option is compared with last. */
    static final List<String> HELP_OPTIONS = List.of("--help", "--version");

    /**
     * Whether {@code --help} or {@code --version} in the place of {@code typed} would work: it is the only word after
     * the command's path ({@code tail}), with no {@code =value}. kbt's {@code search -p KB -q alice --versions a=1}
     * and {@code --versions=a=1} were told {@code did you mean --version?}, which refuses other words. Decided
     * 2026-12-12 (round-27 feedback).
     */
    private static boolean helpWouldWork(String typed, List<String> tail) {
        return !typed.contains("=") && tail.size() == 1 && tail.get(0).equals(typed);
    }

    /** The words after {@code command} (a path of words, or null for the root) in {@code words}; all where it is not found. */
    private static List<String> tailAfter(List<String> words, @Nullable String command) {
        if (command == null) return words;
        List<String> path = List.of(command.split(" "));
        for (int i = 0; i + path.size() <= words.size(); i++)
            if (words.subList(i, i + path.size()).equals(path)) return words.subList(i + path.size(), words.size());
        return words;
    }

    private void tryHelp(CommandSpec spec) {
        tryLine("Try '" + spec.qualifiedName() + " --help' for more information.");
    }

    /**
     * A usage error picocli found before the command ran (an unknown option, an unmatched argument, a missing
     * required option) answered as uni-api's own errors are: {@code Error [CODE]: message} and the exit code
     * the API declares. In a command, a missing required argument and the arguments picocli could not match
     * are reported by the validator, together with every other violation; an unknown command is
     * {@code UNKNOWN_OPERATION}; anything else is {@code BAD_ARGUMENT}.
     */
    private int usageError(ApiDefinition def, CommandLine.ParameterException ex, Map<CommandSpec, Command> commands) {
        CommandSpec spec = ex.getCommandLine().getCommandSpec();
        Command command = commands.get(spec);
        // a group without its command: xweb registered (round-12 feedback)
        if (command == null && String.valueOf(ex.getMessage()).startsWith("Missing required subcommand")
                && !spec.subcommands().isEmpty()) return missingCommand(spec);
        boolean missing = ex instanceof CommandLine.MissingParameterException
                && !String.valueOf(ex.getMessage()).contains("for option");
        // --status --limt: picocli stops at --limt, which is no option and no value either; both are told, as the
        // validator would tell them: --status: needs a value, --limt: is not a parameter of …; did you mean --limit?
        java.util.regex.Matcher expected = EXPECTED_VALUE.matcher(String.valueOf(ex.getMessage()));
        if (command != null && ex instanceof CommandLine.UnmatchedArgumentException u && expected.find()) {
            OptionSpec option = spec.findOption(expected.group(1));
            String found = expected.group(2);
            List<Violation> extra = new ArrayList<>();
            boolean hinted = false;
            if (option != null) {
                String key = option.longestName().replaceFirst("^-+", "");
                String where = def.paramsOf(command.op()).stream().anyMatch(p -> p.name().equals(key)) ? key : option.longestName();
                // --query -n, where -n is no option and like none: the value may be meant, attached it is taken
                // (round-20 feedback)
                String bare = found.contains("=") ? found.substring(0, found.indexOf('=')) : found;
                List<String> names = new ArrayList<>();
                for (OptionSpec o : spec.options()) names.addAll(List.of(o.names()));
                // -v is no -V: the version takes no other words, so it is not meant here (round-21 feedback)
                names.removeAll(List.of("-h", "--help", "-V", "--version"));
                boolean attachable = spec.findOption(bare) == null && Suggestions.similar(bare, names).isEmpty();
                // only where the option takes it, so that following the hint works (--limit -n, --format -text: no),
                // and never the form typed (round-21 feedback)
                String written = attachable ? attachHint(def, command, option, found) : null;
                hinted = written != null;
                // --format -text: the runner's --format and its word, one thing wrong, said once; -json is told
                // --json, as --format=-json is (round-22 feedback; it was -text: is not a parameter … besides)
                boolean runnerFormat = where.equals(formatOption(def, command.op()))
                        && runnerOptions(def, command.op()).contains(where);
                if (runnerFormat && written == null) {
                    hinted = true;
                    String json = jsonOption(def, command.op());
                    if (found.equals("-json") && json.equals("--json") && runnerOptions(def, command.op())
                            .contains(json) && command.argv().stream().noneMatch(t -> t.equals(json)
                            || t.startsWith(json + "="))) written = "did you mean --json?";
                }
                extra.add(new Violation(where, where, "missingValue", written != null ? "needs a value; " + written
                        : "needs a value"));
            }
            List<String> unmatched = new ArrayList<>(u.getUnmatched());
            if (!unmatched.contains(found)) unmatched.add(0, found);
            // the value the hint attaches is no unknown option besides: one thing wrong, said once (round-21 feedback)
            if (hinted) unmatched.remove(found);
            int[] exit = {0};
            if (checked(def, command, unmatched, spec, exit, extra, true) == null) return exit[0];
        }
        if (command != null && (missing || ex instanceof CommandLine.UnmatchedArgumentException)) {
            List<String> unmatched = ex instanceof CommandLine.UnmatchedArgumentException u ? u.getUnmatched()
                    : ex.getCommandLine().getUnmatchedArguments();
            int[] exit = {0};
            if (checked(def, command, unmatched, spec, exit) == null) return exit[0];
        }
        if (command == null && ex instanceof CommandLine.UnmatchedArgumentException u && !u.getUnmatched().isEmpty()) {
            String name = u.getUnmatched().get(0);
            if (!spec.subcommands().isEmpty() && !name.startsWith("-")) return unknownCommand(spec, name);
            String message = "Unexpected argument " + ArgumentValidator.show(name);
            // --hlp: did you mean --help? (round-11 feedback); worded as a command's unknown option, cardui -v was
            // Unknown option "-v" (round-19 feedback)
            if (name.startsWith("-")) {
                String bare = name.contains("=") ? name.substring(0, name.indexOf('=')) : name;
                int depth = spec.qualifiedName().split(" ").length - 1;
                List<String> tail = depth <= lastArgs.size() ? lastArgs.subList(depth, lastArgs.size()) : List.of();
                // help --hlp: --help after help is the root's help
                if (depth == 0 && tail.size() == 2 && tail.get(0).equals("help")) tail = tail.subList(1, 2);
                // only where --help or --version would be all that is typed (round-27 feedback)
                List<String> similar = helpWouldWork(name, tail) ? Suggestions.similar(bare, HELP_OPTIONS) : List.of();
                // cardui -v alone: -V (--version), where no option of the API is v (round-21 feedback)
                if (similar.isEmpty() && depth <= lastArgs.size()
                        && versionMeant(def, bare, lastArgs.subList(depth, lastArgs.size())))
                    similar = List.of("-V (--version)");
                message = bare + ": " + ArgumentValidator.unknownMessage(spec.name(), bare, HELP_OPTIONS, "options",
                        true, similar);
            }
            int exit = fail(executor.resolveError(null, ModelBuilder.error(StandardErrors.BAD_ARGUMENT.code(), message).build()));
            tryHelp(spec);
            return exit;
        }
        Operation op = command != null ? command.op() : null;
        String message = String.valueOf(ex.getMessage());
        // an option without its value, a boolean option with another value: in the validator's words
        Violation violation = optionViolation(def, op, ex, message);
        // --text -V, --text -h: the help or version word right after an option that takes a value is no help; it may
        // be the value meant (round-21 feedback)
        CommandLine.Model.ArgSpec missingArg = ex.getArgSpec() != null ? ex.getArgSpec()
                : ex instanceof CommandLine.MissingParameterException m && m.getMissing() != null
                && m.getMissing().size() == 1 ? m.getMissing().get(0) : null;
        if (violation != null && command != null && violation.rule().equals("missingValue")
                && missingArg instanceof OptionSpec o) {
            String next = wordAfter(command.argv(), spec.name(), o.names());
            String hint = next != null && isHelpOption(next) ? attachHint(def, command, o, next) : null;
            if (hint != null) violation = new Violation(violation.parameter(), violation.path(), violation.rule(),
                    violation.message() + "; " + hint);
        }
        if (violation != null) {
            if (op != null && violation.parameter().equals("json") && takesJsonParam(def, op))
                violation = new Violation(violation.parameter(), violation.path(), violation.rule(), violation.message()
                        + "; here --json is the parameter json, for JSON output use --output-json");
            Violation shown = violation;
            ArgumentErrors errors = new ArgumentErrors(List.of(shown), v -> op != null ? cliName(def, op, v) : v.path());
            int exit = fail(executor.resolveError(op, errors), errors);
            tryHelp(spec);
            return exit;
        }
        if (op != null && message.contains("'--json'") && takesJsonParam(def, op))
            message += "; here --json is the parameter json, for JSON output use --output-json";
        int exit = fail(executor.resolveError(op, ModelBuilder.error(StandardErrors.BAD_ARGUMENT.code(), message).build()));
        tryHelp(spec);
        return exit;
    }

    /**
     * The usage error of one option as a violation: {@code --value: needs a value} where picocli says
     * "Missing required parameter for option '--value' (<text>)", {@code --dry: must be true or false, got "yes"}
     * where it cannot convert a boolean; null for any other.
     */
    private static @Nullable Violation optionViolation(ApiDefinition def, @Nullable Operation op,
                                                       CommandLine.ParameterException ex, String message) {
        CommandLine.Model.ArgSpec arg = ex instanceof CommandLine.OverwrittenOptionException o ? o.getOverwritten()
                : ex.getArgSpec();
        if (arg == null && ex instanceof CommandLine.MissingParameterException m && m.getMissing() != null
                && m.getMissing().size() == 1) arg = m.getMissing().get(0);
        // --json=false: picocli's "option '--json' should be specified without 'false' parameter" (round-16 feedback)
        java.util.regex.Matcher without = java.util.regex.Pattern
                .compile("option '(-[^']+)' should be specified without '[^']*' parameter").matcher(message);
        if (without.find()) {
            String given = without.group(1);
            return new Violation(given, given, "type", "takes no value; give " + given + " alone, or leave it out");
        }
        if (!(arg instanceof OptionSpec option)) return null;
        String name = option.longestName();
        String key = name.replaceFirst("^-+", "");
        boolean isParam = op != null && def.paramsOf(op).stream().anyMatch(p -> p.name().equals(key));
        String where = isParam ? key : name;
        if (message.startsWith("Missing required parameter for option") || message.startsWith("Expected parameter for option"))
            return new Violation(where, where, "missingValue", "needs a value");
        boolean takesNoValue = option.arity().max() == 0;
        boolean isSwitch = option.type() == Boolean.class || option.type() == boolean.class;
        // --target a --target b: in uni-api's words, not picocli's "should be specified only once" (round-15); a
        // switch, --json --json, is given once (round 16)
        if (ex instanceof CommandLine.OverwrittenOptionException)
            return new Violation(where, where, "repeated", takesNoValue || isSwitch
                    ? "is given more than once; give it once" : "is given more than once; it takes one value");
        if (message.startsWith("Invalid value for option") && (option.type() == Boolean.class || option.type() == boolean.class)
                && ex.getValue() != null)
        {
            // --dryRun=yes: how to give it, as a yes after a switch is told (round-17 feedback), the form the word
            // meant (round-23 feedback)
            Parameter p = isParam ? def.paramsOf(op).stream().filter(q -> q.name().equals(key)).findFirst().orElse(null)
                    : null;
            return new Violation(where, where, "type", "must be true or false, got " + ArgumentValidator.show(ex.getValue())
                    + "; " + switchForm(name, ex.getValue(), p != null && onByDefault(def, p)));
        }
        return null;
    }

    /**
     * {@code to give "-n" as its value, write --q=-n}, for a word of its own that looks like an option after an option
     * that needs a value: only where the option takes the word, so that following it works ({@code --limit -n} and
     * {@code --format -text} are told nothing), and never where that form is what was typed. Null otherwise. Decided
     * 2026-12-12 (round-21 feedback; round 20 told {@code --format=-text} to write {@code --format=-text}).
     */
    private static @Nullable String attachHint(ApiDefinition def, Command command, OptionSpec option, String word) {
        Operation op = command.op();
        String name = option.longestName();
        String key = name.replaceFirst("^-+", "");
        Parameter p = def.paramsOf(op).stream().filter(x -> !(x instanceof PositionalParam) && x.name().equals(key))
                .findFirst().orElse(null);
        boolean takes = p != null ? !isSwitch(def, p) && takes(def, p, word)
                : name.equals(formatOption(def, op)) && isFormatName(def, op, word);
        if (!takes) return null;
        for (String n : option.names())
            for (String t : command.argv())
                if (t.equals(n + "=" + word) || !n.startsWith("--") && t.equals(n + word)) return null;
        return "to give " + ArgumentValidator.show(word) + " as its value, write " + name + "=" + shellWord(word);
    }

    /** The word right after the first of {@code names} after the command's name, or null. */
    private static @Nullable String wordAfter(List<String> argv, String command, String[] names) {
        int from = Math.max(0, Math.min(argv.indexOf(command) + 1, argv.size()));
        for (int t = from; t + 1 < argv.size(); t++)
            if (List.of(names).contains(argv.get(t))) return argv.get(t + 1);
        return null;
    }

    /** picocli's "Expected parameter for option '--status' but found '--limt'": the option and the word it found. */
    private static final java.util.regex.Pattern EXPECTED_VALUE =
            java.util.regex.Pattern.compile("Expected parameter for option '([^']+)' but found '([^']*)'");

    private static boolean takesJsonParam(ApiDefinition def, Operation op) {
        return op.result() != null && def.paramsOf(op).stream().anyMatch(p -> p.name().equals("json"));
    }

    private CommandSpec buildSubcommand(ApiDefinition def, Operation op, Map<CommandSpec, Command> commands,
                                        List<String> argv, String[] versionLines) {
        Map<String, Object> argsMap = new HashMap<>();
        // --format or --json, kept apart from the operation's arguments: the format asked for, then --format's
        // value and "json" for --json, which must not contradict each other (round-16 feedback)
        String[] formatName = {null, null, null};
        // -q, -y, and --json of a command without a result (spec-cli)
        boolean[] flags = {false, false, false};
        CommandSpec[] self = {null};
        Command me = new Command(op, argsMap, formatName, argv);

        Callable<Integer> command = () -> {
            int[] exit = {0};
            Map<String, Object> args = checked(def, me, List.of(), self[0], exit);
            if (args == null) return exit[0];
            // marked as text, so that an executor sending them on as JSON knows to convert them
            TextArguments callArgs = TextArguments.of(args).quiet(flags[0] || quiet);
            // asked before it runs, or refused where no one can be asked (spec-cli)
            if (com.calpano.uniapi.model.Effects.changesState(op) && !flags[1]) {
                Integer refused = confirm(def, op, args);
                if (refused != null) return refused;
            }
            ResultFormat format = null;
            if (op.result() != null) {
                List<ResultFormat> formats = cliFormats(op.result());
                // checked() has reported a format that is none of these, with the other violations
                format = formatName[0] == null ? resultFormatFor(op.result())
                        : cliFormat(formatName[0], formats).orElseThrow();
                if (terminal && !Formats.isText(format.mediaType()))
                    throw new CommandLine.ParameterException(self[0].commandLine(), "The " + format.name()
                            + " result is binary and would garble the terminal: redirect it to a file (> out."
                            + format.name() + ")");
            }
            ExecutionOutcome outcome;
            try {
                outcome = format != null
                        ? executor.execute(op, callArgs, format)
                        : executor.execute(op, callArgs);
            } catch (RuntimeException e) {
                return fail(def, op, StandardErrors.INTERNAL_ERROR, op.name() + " failed: "
                        + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            }
            if (outcome instanceof ExecutionOutcome.Failure(OperationError failed)) {
                // a defaulted argument a message names says so: --cardLevels (default 5)
                OperationError error = Arguments.markDefaults(failed, callArgs);
                // an executor's violations name options as the validator's do
                OperationError shown = error instanceof ArgumentErrors errors
                        ? errors.namedBy(v -> cliName(def, op, v)) : error;
                OperationError resolved = executor.resolveError(op, shown);
                int code = fail(resolved, shown instanceof ArgumentErrors errors ? errors : null);
                if (StandardErrors.BAD_ARGUMENT.code().equals(resolved.code())) tryHelp(self[0]);
                return code;
            }
            Object value = ((ExecutionOutcome.Success) outcome).value();
            if (format == null && flags[2]) {
                // --json of a command without a result: {}, or what it returned all the same
                String json = value == null ? "{}" : ResultOutput.of(op, Formats.JSON, value, def,
                        ResultRenderer.Audience.PROGRAM, outCharset).text();
                writeResult(jsonInOutputCharset(json));
                out.flush();
                return 0;
            }
            if (format == null) {
                return value == null ? 0 : writeText(def, op, value.toString(), false);
            }
            // --json where the result does not declare JSON: uni-api renders the value; a document the executor
            // wrote (a Markdown page for text) has no JSON form
            if (value instanceof Rendered r && format.name().equals(Formats.JSON.name()) && !isJson(r.mediaType())
                    && op.result().formats().stream().noneMatch(f -> f.name().equals(Formats.JSON.name())))
                return fail(def, op, StandardErrors.RESULT_FORMAT, op.name() + " returned a " + r.mediaType()
                        + " document, which has no JSON form; leave out " + jsonOption(def, op));
            // a document in its own media type, as the operation or a server wrote it: its bytes, never decoded and
            // encoded again in the output's charset, which made "Zürich" "Z?rich" under LC_ALL=C (round-33 feedback)
            byte[] document;
            try {
                document = documentBytes(format, value);
            } catch (java.io.IOException | RuntimeException e) {
                return fail(def, op, StandardErrors.RESULT_FORMAT, "Reading the " + format.name() + " result of "
                        + op.name() + " failed: " + e.getMessage());
            }
            if (document != null) {
                writeDocument(document);
                return 0;
            }
            ResultOutput output;
            try {
                output = ResultOutput.of(op, format, value, def,
                        terminal ? ResultRenderer.Audience.TERMINAL : ResultRenderer.Audience.PROGRAM, outCharset);
            } catch (RuntimeException e) {
                return fail(def, op, StandardErrors.RESULT_FORMAT, String.valueOf(e.getMessage()));
            }
            if (output.isText()) {
                if (isJsonText(op, format, value, output.mediaType())) {
                    writeResult(jsonInOutputCharset(output.text()));
                    out.flush();
                } else {
                    return writeText(def, op, output.text(), cliFormats(op.result()).stream()
                            .anyMatch(f -> f.name().equals(Formats.JSON.name())));
                }
            } else {
                if (bytesOut == null) {
                    if (jsonOutput) return fail(def, op, StandardErrors.RESULT_FORMAT,
                            "the " + format.name() + " result is binary, and this CLI writes only text");
                    err.println("Error: the " + format.name() + " result is binary, and this CLI writes only text");
                    err.flush();
                    return 1;
                }
                out.flush();
                bytesOut.write(output.bytes());
                bytesOut.flush();
            }
            return 0;
        };

        CommandSpec subSpec = CommandSpec.wrapWithoutInspection(command);
        self[0] = subSpec;
        commands.put(subSpec, me);
        subSpec.name(op.name()).mixinStandardHelpOptions(true);
        // cmd -V printed an empty line, exit 0: picocli's -V of a command prints the command's own version, which was
        // unset; every command and group has the root's (round-18 feedback)
        subSpec.version(versionLines);
        subSpec.usageMessage().requiredOptionMarker('*');
        // the options in the order they are declared, in the list and in the usage line, so that the order a hint
        // lines words up in is the one help shows (round-14 feedback; was alphabetical, picocli's default)
        subSpec.usageMessage().sortOptions(false).sortSynopsis(false);
        if (op.description() != null) subSpec.usageMessage().description(op.description());

        for (Parameter param : def.paramsOf(op)) {
            // Marked required in the usage line and with * in the list; picocli reports a missing one as a
            // usage error, which usageError hands to the validator, so that it comes with every violation
            // (not in OFF, which checks nothing, not even what is required)
            boolean required = executor.validation() != Validation.OFF && !(param instanceof Flag)
                    && JsonSchemas.mustGive(def, param);
            if (param instanceof Flag flag) {
                ISetter setter = buildSetter(argsMap, flag.name());
                // a switch, which also takes true or false (--dryRun=false), as a boolean option does
                OptionSpec.Builder builder = OptionSpec.builder("--" + flag.name())
                        .type(Boolean.class)
                        .arity("0..1")
                        .fallbackValue("true")
                        .paramLabel("<bool>")
                        .setter(setter);
                if (flag.shortAlias() != null) builder.names("--" + flag.name(), "-" + flag.shortAlias());
                if (flag.description() != null) builder.description(flag.description());
                subSpec.add(builder.build());

            } else if (param instanceof SingleParam single) {
                ParameterType type = def.resolve(single.type());
                if (type instanceof StreamInType) {
                    OptionSpec.Builder builder = OptionSpec.builder("--" + single.name())
                            .type(String.class)
                            .paramLabel("<file|->")
                            .preprocessor(ATTACHED_VALUE)
                            .setter(buildStreamSetter(argsMap, single.name()));
                    String desc = (single.description() != null ? single.description() : def.descriptionOf(single.type()));
                    if (desc == null) desc = "Path to input file, or - to read from stdin";
                    builder.description(desc).required(required);
                    subSpec.add(builder.build());
                } else if (type instanceof BooleanType) {
                    // a bare switch too: --dry is --dry=true; a following true or false is its value
                    OptionSpec.Builder builder = OptionSpec.builder("--" + single.name())
                            .type(Boolean.class)
                            .arity("0..1")
                            .fallbackValue("true")
                            .paramLabel("<bool>")
                            .setter(buildTextSetter(argsMap, single.name()));
                    if (single.shortAlias() != null) builder.names("--" + single.name(), "-" + single.shortAlias());
                    String desc = (single.description() != null ? single.description() : def.descriptionOf(single.type()));
                    builder.description(describe(desc, null, defaultLine(Arguments.defaultOf(def, single))));
                    subSpec.add(builder.required(required).build());
                } else {
                    boolean isPromptSecret = type instanceof SecretType secret
                            && secret.delivery().contains(SecretDelivery.PROMPT);
                    OptionSpec.Builder builder = OptionSpec.builder("--" + single.name())
                            .type(String.class)
                            .paramLabel(isPromptSecret ? "<secret|->" : label(single.name(), type, false))
                            .preprocessor(ATTACHED_VALUE)
                            .setter(isPromptSecret
                                    ? buildPasswordSetter(argsMap, single.name())
                                    : buildSetter(argsMap, single.name()));
                    if (single.shortAlias() != null) builder.names("--" + single.name(), "-" + single.shortAlias());
                    String desc = (single.description() != null ? single.description() : def.descriptionOf(single.type()));
                    builder.description(describe(desc, constraints(def, type, valuesInLabel(single.name(), type, false)),
                            defaultLine(Arguments.defaultOf(def, single))));
                    if (type instanceof StringType st && !st.enumValues().isEmpty()) {
                        builder.completionCandidates(st.enumValues());
                    }
                    subSpec.add(builder.required(required).build());
                }

            } else if (param instanceof ListParam listParam) {
                ParameterType itemType = def.resolve(listParam.itemType());
                // one value per occurrence, as gh and kubectl do: several by repeating the option or, where the
                // list splits, by the separator; a word after the value is the next argument, so that a stray or
                // mistyped one is reported as itself (round-7 feedback). A bare --status is an error, not an empty list
                OptionSpec.Builder builder = OptionSpec.builder("--" + listParam.name())
                        .type(String[].class)
                        .arity("1")
                        .paramLabel(label(listParam.name(), itemType, listParam.split() != null))
                        .preprocessor(arrayText(listParam, me.arrayText(), listParam.split() != null
                                && !listParam.split().isEmpty() ? noItem(listParam, me.noItem()) : ATTACHED_VALUE))
                        .getter(buildListGetter(argsMap, listParam.name()))
                        .setter(buildListSetter(argsMap, listParam.name(), listParam.split() != null
                                && !listParam.split().isEmpty()));
                // the items trimmed, as SplitItems reads them: -H "java, dir" is java and dir (round-24 feedback)
                if (listParam.split() != null)
                    builder.splitRegex(listParam.split().isBlank() ? java.util.regex.Pattern.quote(listParam.split())
                                    : "\\s*" + java.util.regex.Pattern.quote(listParam.split()) + "\\s*")
                            .splitRegexSynopsisLabel(listParam.split());
                if (listParam.shortAlias() != null) builder.names("--" + listParam.name(), "-" + listParam.shortAlias());
                String desc = (listParam.description() != null ? listParam.description() : def.descriptionOf(listParam.itemType()));
                List<String> listConstraints = new ArrayList<>();
                String items = constraints(def, itemType, valuesInLabel(listParam.name(), itemType, listParam.split() != null));
                // what each item must be, apart from what the list must be
                if (items != null) listConstraints.add("each item " + Character.toLowerCase(items.charAt(0))
                        + items.substring(1, items.length() - 1).replace("; ", ", "));
                String size = range(listParam.minSize() > 0 ? (long) listParam.minSize() : null,
                        listParam.maxSize() != null ? (long) listParam.maxSize() : null, "item", "items");
                if (size != null) listConstraints.add(size);
                listConstraints.add(listParam.split() != null
                        ? "several: repeat the option, or separate them with " + separatorWords(listParam.split())
                        : "several: repeat the option");
                builder.description(describe(desc, sentence(listConstraints), defaultLine(Arguments.defaultOf(def, listParam))));
                if (itemType instanceof StringType st && !st.enumValues().isEmpty()) {
                    builder.completionCandidates(st.enumValues());
                }
                subSpec.add(builder.required(required).build());

            } else if (param instanceof PositionalParam positional) {
                String key = positional.name().isEmpty() ? "#" + positional.index() : positional.name();
                String label = positionalLabel(positional);
                if (def.resolve(positional.type()) instanceof StreamInType) {
                    PositionalParamSpec.Builder builder = PositionalParamSpec.builder()
                            .paramLabel("<file|->")
                            .index(String.valueOf(positional.index()))
                            .arity(required ? "1" : "0..1")
                            .type(String.class)
                            .setter(buildStreamSetter(argsMap, key));
                    String desc = (positional.description() != null ? positional.description() : def.descriptionOf(positional.type()));
                    if (desc != null) builder.description(desc);
                    subSpec.add(builder.build());
                } else {
                    PositionalParamSpec.Builder builder = PositionalParamSpec.builder()
                            .paramLabel("<" + label + ">")
                            .index(String.valueOf(positional.index()))
                            .arity(required ? "1" : "0..1")
                            .type(String.class)
                            .setter(buildSetter(argsMap, key));
                    String desc = (positional.description() != null ? positional.description() : def.descriptionOf(positional.type()));
                    ParameterType ptype = def.resolve(positional.type());
                    builder.description(describe(desc, constraints(def, ptype, false), defaultLine(Arguments.defaultOf(def, positional))));
                    subSpec.add(builder.build());
                }
            }
        }

        if (op.result() != null) addFormatOptions(def, subSpec, op, formatName);
        addGlobalOptions(def, subSpec, op, flags);
        listExitCodes(subSpec, cliErrors(def, op));
        tidyUsage(subSpec);
        return subSpec;
    }

    private static String positionalLabel(PositionalParam pp) {
        return pp.name().isEmpty() ? "arg" + pp.index() : pp.name();
    }

    // ── Help: what a value may be ─────────────────────────────────────────────

    /** The description lines of an option: its description, its constraints, its default; none if none. */
    private static String[] describe(@Nullable String description, @Nullable String constraints, @Nullable String dflt) {
        List<String> lines = new ArrayList<>();
        if (description != null && !description.isBlank()) lines.add(description);
        if (constraints != null && dflt != null) lines.add(constraints + " " + dflt);
        else if (constraints != null) lines.add(constraints);
        else if (dflt != null) lines.add(dflt);
        return lines.toArray(String[]::new);
    }

    /**
     * {@code Default: grid.}, the value as {@link Arguments#showDefault} writes it: a plain word or number as it is,
     * anything else quoted ({@code Default: ".".}); null for none.
     */
    static @Nullable String defaultLine(@Nullable Object dflt) {
        if (dflt == null) return null;
        return "Default: " + Arguments.showDefault(dflt) + ".";
    }

    /**
     * What validation will check of a value of this type, as one sentence for the help: {@code From 1 to 100.},
     * {@code One of basic, pro (any case); also professional for pro.}, {@code 3 to 20 characters; not blank;
     * must be a lowercase name.}; null when there is nothing to say.
     *
     * @param valuesInLabel whether the option's label lists the enum values already ({@code <basic|pro>}): then
     *                      only how else they may be spelled is said, {@code In any case; also professional for pro.}
     */
    static @Nullable String constraints(ApiDefinition def, ParameterType declared, boolean valuesInLabel) {
        ParameterType type;
        try {
            type = def.resolve(declared);
        } catch (IllegalArgumentException unresolvable) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        switch (type) {
            case StringType st -> {
                List<String> how = new ArrayList<>();
                if (st.enumCaseInsensitive()) how.add(valuesInLabel ? "in any case" : "any case");
                if (st.enumOptionalPrefix() != null) how.add(com.calpano.uniapi.validation.Enums.prefixRule(st));
                if (!st.enumValues().isEmpty() && !valuesInLabel)
                    parts.add("one of " + String.join(", ", st.enumValues()) + (how.isEmpty() ? "" : " (" + String.join(", ", how) + ")"));
                else if (!how.isEmpty()) parts.add(String.join(", ", how));
                if (!st.enumSynonyms().isEmpty()) parts.add("also " + com.calpano.uniapi.validation.Enums.synonyms(st));
                String length = range(st.minLength() != null ? (long) st.minLength() : null,
                        st.maxLength() != null ? (long) st.maxLength() : null, "character", "characters");
                if (length != null) parts.add(length);
                if (st.notBlank()) parts.add("not blank");
                if (st.pattern() != null)
                    parts.add(st.patternDescription() != null ? "must be " + st.patternDescription() : "matching " + st.pattern());
                if (st.format() != null) parts.add("format " + st.format());
            }
            case IntegerType it -> {
                if (!it.enumValues().isEmpty())
                    parts.add("one of " + String.join(", ", it.enumValues().stream().map(String::valueOf).toList()));
                String r = bounds(it.minValue(), it.minExclusive(), it.maxValue(), it.maxExclusive());
                if (r != null) parts.add(r);
            }
            case NumberType nt -> {
                if (!nt.enumValues().isEmpty())
                    parts.add("one of " + String.join(", ", nt.enumValues().stream().map(ArgumentValidator::show).toList()));
                String r = bounds(nt.minValue() != null ? ArgumentValidator.show(nt.minValue()) : null, nt.minExclusive(),
                        nt.maxValue() != null ? ArgumentValidator.show(nt.maxValue()) : null, nt.maxExclusive());
                if (r != null) parts.add(r);
            }
            case ArrayType at -> {
                String r = range(at.minItems() > 0 ? (long) at.minItems() : null,
                        at.maxItems() != null ? (long) at.maxItems() : null, "item", "items");
                if (r != null) parts.add(r);
            }
            default -> { }
        }
        return sentence(parts);
    }

    /**
     * Numeric bounds as {@link #range} says them, with exclusive ones: {@code more than 0}, {@code less than 1},
     * {@code more than 0 and at most 100}; null for none.
     */
    private static @Nullable String bounds(@Nullable Object min, boolean minExclusive, @Nullable Object max,
                                           boolean maxExclusive) {
        if (!minExclusive && !maxExclusive) return range(min, max, null, null);
        String lower = min == null ? null : (minExclusive ? "more than " : "at least ") + min;
        String upper = max == null ? null : (maxExclusive ? "less than " : "at most ") + max;
        if (lower != null && upper != null) return lower + " and " + upper;
        return lower != null ? lower : upper;
    }

    /**
     * {@code 1 to 100 items}, {@code at least 1 item}, {@code at most 5 characters}: the unit singular after
     * 1; null for neither bound.
     */
    private static @Nullable String range(@Nullable Object min, @Nullable Object max, @Nullable String one,
                                          @Nullable String many) {
        if (min != null && max != null)
            return min.equals(max) ? "exactly " + min + unit(min, one, many) : min + " to " + max + unit(max, one, many);
        if (min != null) return "at least " + min + unit(min, one, many);
        if (max != null) return "at most " + max + unit(max, one, many);
        return null;
    }

    private static String unit(Object n, @Nullable String one, @Nullable String many) {
        if (many == null) return "";
        return " " + ("1".equals(String.valueOf(n)) ? one : many);
    }

    /** The parts as one sentence: first letter up, joined with {@code ; }, a full stop; null for none. */
    private static @Nullable String sentence(List<String> parts) {
        if (parts.isEmpty()) return null;
        String s = String.join("; ", parts);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1) + ".";
    }

    // ── Errors ────────────────────────────────────────────────────────────────

    /**
     * Where a violation is, as the command line says it: {@code --quantity} for a named parameter,
     * {@code <file>} for a positional, then the rest of the path ({@code --order.items[2]}).
     */
    private static String cliName(ApiDefinition def, Operation op, Violation v) {
        String rest = v.path().substring(Math.min(v.parameter().length(), v.path().length()));
        for (Parameter p : def.paramsOf(op)) {
            if (!ArgumentValidator.keyOf(p).equals(v.parameter())) continue;
            if (p instanceof PositionalParam pp) return "<" + positionalLabel(pp) + ">" + rest;
            return "--" + p.name() + rest;
        }
        return v.path();
    }

    /** Reports one of uni-api's own errors, as the API declares it; returns its exit code. */
    private int fail(ApiDefinition def, Operation op, OperationError standard, String message) {
        return fail(executor.resolveError(op, ModelBuilder.error(standard.code(), message).build()));
    }

    /** {@code Error [CODE]: message} on standard error; returns the exit code. */
    private int fail(OperationError error) {
        return fail(error, error instanceof ArgumentErrors errors ? errors : null);
    }

    /**
     * {@link #fail(OperationError)}, where resolving the error dropped its violations: under {@code --json} they are
     * its {@code details}, as REST answers them.
     */
    private int fail(OperationError error, @Nullable ArgumentErrors violations) {
        if (jsonOutput) {
            // --json: one JSON object on standard error, as REST's error body, under "error" (spec-cli)
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", error.code());
            body.put("message", error.message());
            if (violations != null && !violations.violations().isEmpty())
                body.put("details", violations.violations().stream().map(com.calpano.uniapi.io.ErrorResponses::detail)
                        .toList());
            String json;
            try {
                json = ERROR_JSON.writeValueAsString(Map.of("error", body));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                json = "{\"error\":{\"code\":\"" + error.code() + "\",\"message\":\"\"}}";
            }
            err.println(ResultRenderer.escapedFor(json, errCharset));
            err.flush();
            return error.resolvedExitCode();
        }
        // half of a surrogate pair as its escape, never "?" (round-31 feedback)
        err.println("Error [" + error.code() + "]: " + WholeCharacters.escaped(error.message()));
        err.flush();
        return error.resolvedExitCode();
    }

    /** A {@code Try '… --help'} line after an error, left out under {@code --json}, where standard error is JSON. */
    private void tryLine(String text) {
        if (jsonOutput) return;
        err.println(text);
        err.flush();
    }

    /**
     * The errors a command can end with: the operation's and the API's, the executor's
     * {@link IExecutor#clientErrors()}, and of the standard ones those this CLI raises for it:
     * {@code BAD_ARGUMENT} and {@code INTERNAL_ERROR} always, {@code RESULT_FORMAT} for an operation with a
     * result, {@code UNREACHABLE}, {@code BAD_RESPONSE}, {@code NO_ROUTE} and {@code METHOD_NOT_ALLOWED} when the
     * executor is a {@link RemoteRestExecutor};
     * never those the executor {@link IExecutor#replacedErrors() replaced}. A standard error the API, the
     * operation or the executor declares itself is listed anyway.
     */
    private List<OperationError> cliErrors(ApiDefinition def, Operation op) {
        List<OperationError> errors = new ArrayList<>();
        List<OperationError> client = executor.clientErrors();
        for (OperationError e : executor.errorsOf(op)) {
            String code = e.code();
            boolean declared = op.errors().stream().anyMatch(o -> o.code().equals(code))
                    || def.errors().stream().anyMatch(a -> a.code().equals(code) && !op.leavesOut(code))
                    || client.stream().anyMatch(c -> c.code().equals(code));
            if (!StandardErrors.isStandard(code) || declared || raises(code, op)) errors.add(e);
        }
        // a command that changes state asks first: refused without -y where no one can be asked, or declined
        if (com.calpano.uniapi.model.Effects.changesState(op))
            for (OperationError confirmation : StandardErrors.CONFIRMATION)
                if (errors.stream().noneMatch(e -> e.code().equals(confirmation.code())))
                    errors.add(executor.resolveError(op, ModelBuilder.error(confirmation.code(), confirmation.message())
                            .build()));
        // a server's NO_ROUTE and METHOD_NOT_ALLOWED come back through a RemoteRestExecutor, with their exit codes:
        // listed, as the API resolves them (decided 2026-12-12, round-31 feedback)
        if (executor instanceof RemoteRestExecutor) {
            for (OperationError route : List.of(StandardErrors.NO_ROUTE, StandardErrors.METHOD_NOT_ALLOWED)) {
                if (executor.replacedErrors().contains(route.code())
                        || errors.stream().anyMatch(e -> e.code().equals(route.code()))) continue;
                errors.add(executor.resolveError(op, ModelBuilder.error(route.code(), route.message()).build()));
            }
        }
        return errors;
    }

    private boolean raises(String standardCode, Operation op) {
        if (standardCode.equals(StandardErrors.BAD_ARGUMENT.code()) || standardCode.equals(StandardErrors.INTERNAL_ERROR.code()))
            return true;
        if (standardCode.equals(StandardErrors.RESULT_FORMAT.code())) return op.result() != null;
        if (standardCode.equals(StandardErrors.UNREACHABLE.code()) || standardCode.equals(StandardErrors.BAD_RESPONSE.code()))
            return executor instanceof RemoteRestExecutor;
        return false;   // UNKNOWN_OPERATION belongs to the root; NOT_ACCEPTABLE to REST
    }

    /** The root's list: every command's errors, and {@code UNKNOWN_OPERATION} for a command that does not exist. */
    private List<OperationError> rootErrors(ApiDefinition def) {
        Map<String, OperationError> union = new LinkedHashMap<>();
        List<Operation> ops = new ArrayList<>();
        collectOperations(def.operations(), def.groups(), ops);
        for (Operation op : ops)
            for (OperationError e : cliErrors(def, op))
                union.putIfAbsent(e.code() + "\u0000" + e.resolvedExitCode(), e);
        OperationError unknown = executor.errorsOf(null).stream()
                .filter(e -> e.code().equals(StandardErrors.UNKNOWN_OPERATION.code())).findFirst().orElse(null);
        if (unknown != null) union.putIfAbsent(unknown.code() + "\u0000" + unknown.resolvedExitCode(), unknown);
        return List.copyOf(union.values());
    }

    private static void collectOperations(List<Operation> ops, List<OperationGroup> groups, List<Operation> into) {
        into.addAll(ops);
        for (OperationGroup g : groups) collectOperations(g.operations(), g.nested(), into);
    }

    /**
     * The help's exit code list: each exit code, in numeric order, with the error codes that exit with it, in
     * alphabetical order, so that the root and every command list them alike (round-7 feedback; was lookup order,
     * which differed between the root's union and a command's own list).
     */
    private static void listExitCodes(CommandSpec spec, List<OperationError> errors) {
        Map<Integer, java.util.SortedSet<String>> byExit = new TreeMap<>();
        for (OperationError e : errors)
            byExit.computeIfAbsent(e.resolvedExitCode(), k -> new java.util.TreeSet<>()).add(e.code());
        Map<String, String> list = new LinkedHashMap<>();
        byExit.forEach((exit, codes) -> list.put(String.valueOf(exit), String.join(", ", codes)));
        spec.usageMessage().exitCodeListHeading("%nExit codes:%n").exitCodeList(list);
    }

    // ── Result formats ────────────────────────────────────────────────────────

    /**
     * The formats the CLI offers: the declared ones, and the text view where uni-api renders the result from its
     * value, which is where a text view exists (a declared one, or the generic {@code key: value} lines and table).
     * A result the operation writes itself in each of its formats (a Markdown report, a PDF) has no value to show as
     * text, so the CLI offers its declared formats only; MCP and REST offer the declared formats in every case.
     * Decided 2026-12-11 (round-7 feedback).
     */
    static List<ResultFormat> cliFormats(OperationResult result) {
        List<ResultFormat> formats = new ArrayList<>(result.formats());
        boolean rendered = formats.stream().anyMatch(f -> f.producer() == ResultFormat.Producer.RENDERER);
        if (rendered && formats.stream().noneMatch(f -> f.name().equals(Formats.TEXT.name())
                || f.mediaType().equals(Formats.TEXT.mediaType())))
            formats.add(Formats.TEXT);
        // --json on every command whose result uni-api renders from its value, declared or not (spec-cli)
        if (rendered && formats.stream().noneMatch(f -> f.name().equals(Formats.JSON.name()) || isJson(f.mediaType())))
            formats.add(Formats.JSON);
        return formats;
    }

    /**
     * The format without {@code --format}, as {@code gh} and {@code kubectl} choose it: when uni-api
     * renders the default format, the text view, which is aligned for a terminal and tab-separated
     * for a pipe; otherwise the default format the operation produces, a Markdown report say.
     * {@code --json} is how a script asks for JSON.
     */
    private ResultFormat resultFormatFor(OperationResult result) {
        ResultFormat dflt = result.defaultFormat();
        if (dflt.producer() == ResultFormat.Producer.OPERATION) return dflt;
        return cliFormats(result).stream()
                .filter(f -> f.mediaType().equals(Formats.TEXT.mediaType()) || f.name().equals(Formats.TEXT.name()))
                .findFirst().orElse(dflt);
    }

    /**
     * {@code --format <name>} and {@code --json}. An operation parameter of the same name keeps it: then the
     * option is {@code --output-format}, or {@code --output-json}, so that the output choice keeps working;
     * the help says which. See {@code doc/features/cli-customisation.adoc}.
     */
    private void addFormatOptions(ApiDefinition def, CommandSpec spec, Operation op, String[] formatName) {
        List<ResultFormat> formats = cliFormats(op.result());
        if (formats.size() < 2) return;
        boolean formatTaken = def.paramsOf(op).stream().anyMatch(p -> p.name().equals("format"));
        boolean jsonTaken = def.paramsOf(op).stream().anyMatch(p -> p.name().equals("json"));
        String formatOption = formatOption(def, op);
        // aligned and tab-separated only where the result declares a table or fields view: a string, a value that
        // presents itself (TextPresentable) or a JSON view is no table (round-34 feedback)
        com.calpano.uniapi.model.core.TextView view = op.result().textView();
        boolean table = view != null && (view.kind() == com.calpano.uniapi.model.core.TextView.Kind.TABLE
                || view.kind() == com.calpano.uniapi.model.core.TextView.Kind.FIELDS);
        String dflt = op.result().defaultFormat().producer() == ResultFormat.Producer.RENDERER
                ? (table ? "text (aligned on a terminal, tab-separated in a pipe)" : "text")
                : op.result().defaultFormat().name();
        spec.add(OptionSpec.builder(formatOption)
                .type(String.class)
                .paramLabel("<format>")
                .completionCandidates(formats.stream().map(ResultFormat::name).toList())
                .description("Result format: " + names(formats) + ". Default: " + dflt + "."
                        + (formatTaken ? " (--format is this command's parameter format.)" : ""))
                // --format=-text is the value "-text", as any option's attached value (round-21 feedback)
                .preprocessor(ATTACHED_VALUE)
                .setter(new ISetter() {
                    @Override public <T> T set(T value) {
                        formatName[0] = attachedValue((String) value);
                        formatName[1] = formatName[0];
                        return null;
                    }
                })
                .build());
        if (formats.stream().anyMatch(f -> f.name().equals("json"))) {
            // a switch as an operation's: --json=true, --json=false, --json true (round-22 feedback; --json=false was
            // refused while --json yes was told to give it)
            spec.add(OptionSpec.builder(jsonTaken ? "--output-json" : "--json")
                    .type(Boolean.class)
                    .arity("0..1")
                    .fallbackValue("true")
                    .paramLabel("<bool>")
                    .description("Same as " + formatOption + " json."
                            + (jsonTaken ? " (--json is this command's parameter json.)" : ""))
                    .setter(new ISetter() {
                        @Override public <T> T set(T value) {
                            if (Boolean.TRUE.equals(value)) formatName[0] = formatName[2] = "json";
                            return null;
                        }
                    })
                    .build());
        }
    }

    /** The options the runner adds to a command: {@code --format} and {@code --json}, where the result has them. */
    private static List<String> runnerOptions(ApiDefinition def, Operation op) {
        if (op.result() == null) return List.of();
        List<ResultFormat> formats = cliFormats(op.result());
        if (formats.size() < 2) return List.of();
        List<String> added = new ArrayList<>(List.of(formatOption(def, op)));
        if (formats.stream().anyMatch(f -> f.name().equals("json")))
            added.add(jsonOption(def, op));
        return added;
    }

    /** {@code --json}, or {@code --output-json} where the operation has a parameter named json. */
    private static String jsonOption(ApiDefinition def, Operation op) {
        return def.paramsOf(op).stream().anyMatch(p -> p.name().equals("json")) ? "--output-json" : "--json";
    }

    /** {@code --format}, or {@code --output-format} where the operation has a parameter named format. */
    private static String formatOption(ApiDefinition def, Operation op) {
        return def.paramsOf(op).stream().anyMatch(p -> p.name().equals("format")) ? "--output-format" : "--format";
    }

    private static String names(List<ResultFormat> formats) {
        return String.join(", ", formats.stream().map(ResultFormat::name).toList());
    }

    /**
     * Writes a result, supplying the terminating newline only when the value lacks one.
     *
     * <p>An operation whose result is file content — a rendered document, a generated config — hands
     * back text that already ends with a newline, and {@code println} then writes a second. On a
     * terminal that is invisible. Redirected to a file it is a corrupt copy, and one that shows up
     * only in a byte comparison, which is a bad way to find out.
     */
    private void writeResult(String text) {
        // nothing is nothing: an empty table in a pipe is no line at all, so that `cmd | wc -l` counts 0 (round-9)
        if (text.isEmpty()) return;
        if (text.endsWith("\n")) {
            out.print(text);
        } else {
            out.println(text);
        }
    }

    /**
     * The bytes of a text result that is a document in its own media type: a {@link Rendered} value, which the
     * executor or a server wrote, or a value of a format the operation produces itself (not one uni-api renders); null
     * for anything else, and where there is no byte stream ({@code bytesOut}, a runner on a {@code StringWriter}).
     * Bytes are as they came; text is UTF-8, as REST serves it. Decided 2026-12-12 (round-33 feedback): such text was
     * written through the output's charset, and {@code LC_ALL=C … > page.html} saved {@code <meta charset="utf-8">}
     * and {@code Z?rich}, exit 0.
     */
    private byte @Nullable [] documentBytes(ResultFormat format, @Nullable Object value) throws java.io.IOException {
        if (bytesOut == null || value == null) return null;
        Object content;
        String mediaType;
        if (value instanceof Rendered r) {
            content = r.content();
            mediaType = r.mediaType();
        } else if (format.producer() != ResultFormat.Producer.RENDERER) {
            content = value;
            mediaType = format.mediaType();
        } else {
            return null;
        }
        if (!Formats.isText(mediaType)) return null;   // binary: written as bytes already
        return switch (content) {
            case byte[] b -> b;
            case String s -> s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            case InputStream in -> {
                try (in) {
                    yield in.readAllBytes();
                }
            }
            default -> null;   // ResultOutput says what is wrong with it
        };
    }

    /** A document's bytes on standard output, with a final newline where it has none, as {@link #writeResult}. */
    private void writeDocument(byte[] bytes) throws java.io.IOException {
        out.flush();
        if (bytes.length == 0) return;
        bytesOut.write(bytes);
        if (bytes[bytes.length - 1] != '\n') bytesOut.write('\n');
        bytesOut.flush();
    }

    /**
     * Writes a text result that is not JSON (a string, a table or fields view, a {@code TextPresentable}, YAML, CSV) and
     * returns the exit code. Where {@link #outCharset} cannot encode a character of it, which the writer would make
     * {@code ?}: with standard output no terminal (a file, a pipe), nothing is written, and it is {@code RESULT_FORMAT}
     * with its exit code: {@code the result cannot be written: standard output is US-ASCII (LANG, LC_ALL), which cannot
     * hold "ü" (U+00FC) and 2 other characters of it; the operation ran. To write it, use a UTF-8 locale
     * (LC_ALL=C.UTF-8), or --json} ({@code --json} where the command has it, {@code --output-json} where it has a
     * parameter {@code json}: round-34 feedback). On a terminal it is written as before,
     * those characters as {@code ?}, and a warning follows on standard error. Decided 2026-12-12 (round-33 feedback): a
     * file with {@code ?} is data lost without a word, exit 0; a person's terminal with {@code ?} is a nuisance the
     * person sees, and refusing it would take a readable answer away from a person over an accent.
     */
    private int writeText(ApiDefinition def, Operation op, String text, boolean jsonAvailable) {
        String loss = loss(text);
        // the operation's own switch: --output-json where it has a parameter json (round-34 feedback)
        String remedy = "use a UTF-8 locale (LC_ALL=C.UTF-8)" + (jsonAvailable ? ", or " + jsonOption(def, op) : "");
        if (loss != null && !terminal)
            return fail(def, op, StandardErrors.RESULT_FORMAT, "the result cannot be written: " + loss
                    + "; the operation ran. To write it, " + remedy);
        writeResult(text);
        out.flush();
        if (loss != null && !quiet) {
            err.println("Warning: " + loss + "; shown as ?. To see it whole, " + remedy + ".");
            err.flush();
        }
        return 0;
    }

    /**
     * What {@link #outCharset} cannot encode of {@code text}: {@code standard output is US-ASCII (LANG, LC_ALL), which
     * cannot hold "ü" (U+00FC) and 2 other characters of it}, counting distinct characters; null where it encodes all,
     * or is unknown. Where standard error cannot show the character either, it is named, {@code U+00FC LATIN SMALL
     * LETTER U WITH DIAERESIS}, as a dash hint names a dash, not written twice as {@code "\u00fc" (U+00FC)}. Decided
     * 2026-12-12 (round-34 feedback).
     */
    private @Nullable String loss(String text) {
        // UTF-8 output is never changed: it holds every character (half of a pair, which no charset holds, is "?" there
        // as before; text is no JSON, which has an escape for it)
        if (outCharset == null || outCharset.name().startsWith("UTF-")) return null;
        java.nio.charset.CharsetEncoder encoder = outCharset.newEncoder();
        java.util.Set<Integer> lost = new java.util.LinkedHashSet<>();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int n = Character.charCount(cp);
            boolean half = Character.isSurrogate(text.charAt(i)) && n == 1;
            boolean ok = cp < 0x80 || !half && encoder.canEncode(text.substring(i, i + n));
            if (!ok) lost.add(cp);
            i += n;
        }
        if (lost.isEmpty()) return null;
        int first = lost.iterator().next();
        int count = lost.size();
        return "standard output is " + outCharset.name() + " (LANG, LC_ALL), which cannot hold " + character(first)
                + (count == 1 ? "" : " and " + (count - 1) + " other character" + (count == 2 ? "" : "s")) + " of it";
    }

    /**
     * A character for a message on standard error: {@code "ü" (U+00FC)} where {@link #errCharset} can show it, else
     * {@code U+00FC LATIN SMALL LETTER U WITH DIAERESIS}; half of a surrogate pair as {@code U+D83D (half of a surrogate
     * pair)}.
     */
    private String character(int cp) {
        String code = String.format("U+%04X", cp);
        boolean half = Character.charCount(cp) == 1 && Character.isSurrogate((char) cp);
        String chars = new String(Character.toChars(cp));
        boolean shown = !half && (errCharset == null || errCharset.name().startsWith("UTF-")
                || errCharset.newEncoder().canEncode(chars));
        if (shown) return ArgumentValidator.show(chars) + " (" + code + ")";
        if (half) return code + " (half of a surrogate pair)";
        String name = Character.getName(cp);
        return name == null ? code : code + " " + name;
    }

    /** Enum values whose label would be longer than this, joined with {@code |}, are labelled by the name. */
    static final int MAX_ENUM_LABEL = 30;
    /** More enum values than this are labelled by the name. */
    static final int MAX_ENUM_VALUES = 8;

    /**
     * The label of an option's value: the type's ({@link #typeLabel}), but the parameter's name for an enum
     * whose values do not make a readable label: one that would read as two words ({@code <pinned|not pinned>}),
     * a long one (more than {@value #MAX_ENUM_VALUES} values or {@value #MAX_ENUM_LABEL} characters), or the item
     * of a list that splits, {@code <status>[,<status>...]}. The constraints line lists the values then.
     */
    private static String label(String name, ParameterType type, boolean split) {
        if (type instanceof StringType st && !st.enumValues().isEmpty()
                && (split || st.enumValues().size() > MAX_ENUM_VALUES
                    || String.join("|", st.enumValues()).length() > MAX_ENUM_LABEL
                    || st.enumValues().stream().anyMatch(v -> v.isEmpty() || !v.matches("[^\\s|,<>\\[\\]]+"))))
            return "<" + name + ">";
        return typeLabel(type);
    }

    /** Whether the option's label lists the enum values, so that its help need not repeat them. */
    private static boolean valuesInLabel(String name, ParameterType type, boolean split) {
        return type instanceof StringType st && !st.enumValues().isEmpty() && !label(name, type, split).equals("<" + name + ">");
    }

    /**
     * The usage of a command, tidied: a required option that repeats is shown once, {@code --ids=<text>...}, where
     * picocli writes {@code --ids=<text>... [--ids=<text>...]...}; and the option column is wide enough that
     * picocli does not wrap inside a label ({@code --prio=<prio>[,} / {@code <prio>...]}), up to 40 characters.
     */
    private static void tidyUsage(CommandSpec spec) {
        int widest = 20;
        for (OptionSpec o : spec.options()) {
            String label = o.paramLabel() == null ? "" : o.paramLabel();
            int width = o.longestName().length() + (o.arity().max() == 0 ? 0 : 1 + label.length());
            // --prio=<prio>[,<prio>...]...
            if (o.splitRegex() != null && !o.splitRegex().isEmpty()) width += label.length() + 4 + o.splitRegexSynopsisLabel().length();
            if (o.isMultiValue()) width += 3;
            widest = Math.max(widest, width + 3);
        }
        spec.usageMessage().longOptionsMaxWidth(Math.min(widest, 40));
        Map<String, CommandLine.IHelpSectionRenderer> sections = new LinkedHashMap<>(spec.usageMessage().sectionMap());
        CommandLine.IHelpSectionRenderer synopsis = sections.get(CommandLine.Model.UsageMessageSpec.SECTION_KEY_SYNOPSIS);
        if (synopsis != null) {
            sections.put(CommandLine.Model.UsageMessageSpec.SECTION_KEY_SYNOPSIS,
                    help -> synopsis.render(help).replaceAll("(\\S+)\\s+\\[\\1]\\.\\.\\.", "$1..."));
            spec.usageMessage().sectionMap(sections);
        }
    }

    private static String typeLabel(ParameterType type) {
        return switch (type) {
            case StringType st when !st.enumValues().isEmpty() ->
                    "<" + String.join("|", st.enumValues()) + ">";
            case StringType ignored   -> "<text>";
            case IntegerType ignored  -> "<int>";
            case NumberType ignored   -> "<number>";
            case BooleanType ignored  -> "<bool>";
            case SecretType ignored   -> "<secret>";
            case BlobType ignored     -> "<base64>";
            case StreamInType ignored -> "<file|->";
            case StreamOutType ignored-> "<output>";
            case ArrayType ignored    -> "<json>";   // one argument: a JSON array
            case ObjectType ignored   -> "<json>";
            case AnyType ignored      -> "<json>";
            default                   -> "<value>";
        };
    }

    /**
     * Reads the values collected for a {@link ListParam} so far, as the {@code String[]} picocli
     * accumulates in.
     *
     * <p>This is one half of a pair with {@link #buildListSetter} and neither works alone: picocli
     * accumulates a repeated multi-value option by reading what it already has through the getter and
     * writing the merged array back through the setter. An option built with only a setter leaves the
     * getter as picocli's own default binding, which this setter never writes to, so picocli always
     * reads {@code null} as "nothing so far" and {@code --tag a --tag b} silently yields just
     * {@code [b]}.
     */
    private IGetter buildListGetter(Map<String, Object> argsMap, String key) {
        return new IGetter() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T get() {
                Object value = argsMap.get(key);
                return value == null ? null : (T) ((List<String>) value).toArray(String[]::new);
            }
        };
    }

    /** The mark {@link #ATTACHED_VALUE} puts before a value; no command line can hold it. */
    private static final String ATTACHED = "\u0000";

    /**
     * Marks a value that starts with {@code -} and was given attached to its option, {@code --query=-n} or {@code
     * -q-n}, so that picocli takes it as the value: it refuses every value that looks like an option, attached or
     * not, once {@code setUnmatchedOptionsAllowedAsOptionParameters(false)} (round 7) is set, and said {@code --query:
     * needs a value}. A word of its own that looks like an option, {@code --query -n}, is still refused. The setters
     * take the mark off ({@link #attachedValue}). Decided 2026-12-12 (round-20 feedback).
     */
    private static final CommandLine.IParameterPreprocessor ATTACHED_VALUE = (args, spec, arg, info) -> {
        if (!args.isEmpty()) {
            String value = args.peek();
            boolean attached = !" ".equals(info.get("separator"));
            // --viewBox -10,0,100,100: a word of its own that starts with a negative number is a value, as -1 is
            // (round-21 feedback), unless the command has it as an option (-1 as a short option)
            boolean negative = !attached && startsNegative(value) && spec.findOption(value) == null
                    && spec.findOption(value.substring(0, 2)) == null;
            if (value.length() > 1 && value.startsWith("-") && (attached || negative)) {
                args.pop();
                args.push(ATTACHED + value);
            }
        }
        return false;
    };

    /** A value without {@link #ATTACHED_VALUE}'s mark. */
    private static @Nullable String attachedValue(@Nullable String value) {
        return value == null ? null : value.startsWith(ATTACHED) ? value.substring(ATTACHED.length()) : value;
    }

    /**
     * Stores a {@link ListParam} value as a {@code List<String>} — the same type the REST and MCP
     * adapters put in the map for that parameter, so an {@link IExecutor} reads one type whatever
     * transport called it. The {@code String[]} picocli works in does not leave this class.
     *
     * <p>See {@link #buildListGetter} for why the getter half is required.
     */
    private ISetter buildListSetter(Map<String, Object> argsMap, String key, boolean split) {
        return new ISetter() {
            @Override
            public <T> T set(T value) {
                // the items of a list that splits trimmed, as SplitItems reads them (round-24 feedback)
                if (value != null) argsMap.put(key, java.util.Arrays.stream((String[]) value)
                        .map(UniApiCliRunner::attachedValue).map(v -> split && v != null ? v.strip() : v).toList());
                return value;
            }
        };
    }

    /**
     * {@link #ATTACHED_VALUE}, and for a list that splits, a value with no item ({@code --prio=,}) noted in {@code
     * noItem}: picocli makes it an empty list, which did nothing. Decided 2026-12-12 (round-24 feedback).
     */
    private static CommandLine.IParameterPreprocessor noItem(ListParam list, Map<String, String> noItem) {
        return (args, spec, arg, info) -> {
            boolean done = ATTACHED_VALUE.preprocess(args, spec, arg, info);
            if (!args.isEmpty()) {
                String value = attachedValue(args.peek());
                if (SplitItems.hasNoItem(value, list.split())) noItem.put(list.name(), value);
            }
            return done;
        };
    }

    /**
     * {@code then}, and a value of a list option that is the JSON text of one array noted in {@code arrayText}, as
     * typed, before picocli splits it: {@link #arrayTextViolations} refuses it. Decided 2026-12-12 (round-27 feedback).
     */
    private static CommandLine.IParameterPreprocessor arrayText(ListParam list, Map<String, List<String>> arrayText,
                                                               CommandLine.IParameterPreprocessor then) {
        return (args, spec, arg, info) -> {
            boolean done = then.preprocess(args, spec, arg, info);
            if (!args.isEmpty()) {
                String value = attachedValue(args.peek());
                if (value != null) arrayText.computeIfAbsent(list.name(), k -> new ArrayList<>()).add(value);
            }
            return done;
        };
    }

    /** Stores the text of a typed value: a boolean option hands the executor {@code "true"}, as before. */
    private ISetter buildTextSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            public <T> T set(T value) {
                if (value != null) argsMap.put(key, String.valueOf(value));
                return value;
            }
        };
    }

    private ISetter buildSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            public <T> T set(T value) throws Exception {
                if (value != null) argsMap.put(key, value instanceof String text ? attachedValue(text) : value);
                return value;
            }
        };
    }

    /**
     * Setter for {@link SecretType} parameters with {@link SecretDelivery#PROMPT} delivery.
     * Accepts an inline value or {@code "-"} to read from {@link #in}.
     */
    private ISetter buildPasswordSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            public <T> T set(T value) throws Exception {
                if (value != null) {
                    String raw = attachedValue(value.toString());
                    if ("-".equals(raw)) {
                        String secret = new java.io.BufferedReader(
                                new java.io.InputStreamReader(in)).readLine();
                        if (secret != null) argsMap.put(key, secret);
                    } else {
                        argsMap.put(key, raw);
                    }
                }
                return value;
            }
        };
    }

    /**
     * Setter for {@link StreamInType} parameters. Accepts a file path or {@code "-"} (stdin).
     */
    private ISetter buildStreamSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            public <T> T set(T value) throws Exception {
                if (value != null) {
                    String path = attachedValue(value.toString());
                    InputStream stream = "-".equals(path) ? in : new FileInputStream(path);
                    argsMap.put(key, stream);
                }
                return value;
            }
        };
    }
}
