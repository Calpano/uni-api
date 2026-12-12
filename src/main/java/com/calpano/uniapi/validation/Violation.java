package com.calpano.uniapi.validation;

import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One way in which the arguments of a call break the operation's declaration.
 *
 * @param parameter  the argument it is about: the parameter's name, {@code #0} for an unnamed positional,
 *                   or the unknown key; for a violation about several, the first of {@link #parameters()}
 * @param path       where in the argument: {@code quantity}, {@code order.items[2].plan}; starts with
 *                   {@code parameter}
 * @param rule       the rule, named as the JSON Schema keyword: {@code required}, {@code type}, {@code enum},
 *                   {@code minimum}, {@code maximum}, {@code exclusiveMinimum}, {@code exclusiveMaximum}, {@code minLength}, {@code maxLength}, {@code pattern},
 *                   {@code format}, {@code minItems}, {@code maxItems}, {@code additionalProperties},
 *                   {@code notBlank} for a blank string where {@code StringType.notBlank()},
 *                   {@code unknown} for an argument that names no parameter, {@code duplicate} for a JSON key
 *                   given twice in one object ({@link JsonDuplicates}), {@code missingValue} for a CLI
 *                   option given without its value, or {@code invalid} for what an executor finds wrong
 *                   itself ({@code ExecutionOutcome.badArgument(parameter, message)})
 * @param message    what is wrong, without the path: {@code must be at least 1, got 0}. Never shows the
 *                   value of a secret. It may name its parameters with placeholders, {@link #PARAMETERS}
 *                   ("or"), {@link #PARAMETERS_AND} or one {@link #placeholder} per name, where each
 *                   transport names them in its own way
 * @param parameters the parameters it is about: {@code parameter} alone, or several, as
 *                   {@code ExecutionOutcome.badArgument(List, message)} names them
 */
public record Violation(String parameter, String path, String rule, String message, List<String> parameters) {

    /**
     * In the message of a violation about several parameters, where they are named, joined with "or":
     * {@code Compare with one of {parameters}} reads {@code Compare with one of --other, --rev or --model} on the
     * CLI and {@code Compare with one of other, rev or model} elsewhere.
     */
    public static final String PARAMETERS = "{parameters}";
    /** As {@link #PARAMETERS}, said explicitly: the names joined with "or". */
    public static final String PARAMETERS_OR = "{parameters:or}";
    /** The names joined with "and": {@code {parameters:and} are required} reads {@code --name and --pointer are required}. */
    public static final String PARAMETERS_AND = "{parameters:and}";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]+)}");

    public Violation {
        parameters = parameters == null || parameters.isEmpty() ? List.of(parameter) : List.copyOf(parameters);
    }

    /** A violation about one parameter. */
    public Violation(String parameter, String path, String rule, String message) {
        this(parameter, path, rule, message, List.of(parameter));
    }

    /**
     * A violation about several parameters, none of them more than the others: {@code parameter} and
     * {@code path} are the first.
     */
    public static Violation about(List<String> parameters, String rule, String message) {
        if (parameters.isEmpty()) throw new IllegalArgumentException("No parameters");
        return new Violation(parameters.get(0), parameters.get(0), rule, message, parameters);
    }

    /**
     * Where a message names one parameter in its own place: {@code {cardLevels} must not be more than {levels}}
     * reads {@code --cardLevels must not be more than --levels} on the CLI and {@code cardLevels must not be more
     * than levels} elsewhere. Each name must be one of the violation's {@link #parameters()}.
     */
    public static String placeholder(String name) {
        return "{" + name + "}";
    }

    /** Whether it is about several parameters, or names them in its message. */
    public boolean aboutSeveral() {
        return parameters.size() > 1 || hasPlaceholders();
    }

    /**
     * Whether the message has {@link #PARAMETERS}, {@link #PARAMETERS_AND} or a {@link #placeholder} of a parameter.
     * Only an executor's message (rule {@code invalid}) has placeholders: the validator's show values, and a value
     * such as {@code "{name}"} must stay as it was sent.
     */
    public boolean hasPlaceholders() {
        if (!"invalid".equals(rule)) return false;
        Matcher m = PLACEHOLDER.matcher(message);
        while (m.find()) if (known(m.group(1))) return true;
        return false;
    }

    private boolean known(String token) {
        return token.equals("parameters") || token.equals("parameters:or") || token.equals("parameters:and")
                || parameters.contains(token);
    }

    /** {@code a}, {@code a or b}, {@code a, b or c}: the names as a sentence lists them. */
    public static String list(List<String> names) {
        return join(names, "or");
    }

    /** {@code a}, {@code a and b}, {@code a, b and c}. */
    public static String listAnd(List<String> names) {
        return join(names, "and");
    }

    private static String join(List<String> names, String conjunction) {
        if (names.size() <= 1) return String.join("", names);
        return String.join(", ", names.subList(0, names.size() - 1)) + " " + conjunction + " " + names.get(names.size() - 1);
    }

    /**
     * The line an error message shows for it, with each parameter named by {@code name}: {@code path: message}
     * for one; with placeholders, the message with each replaced ({@link #PARAMETERS}, {@link #PARAMETERS_AND},
     * {@link #placeholder}); else, for several, the names before the message ({@code other, rev or model: message}).
     */
    public String line(Function<String, String> name) {
        if (!aboutSeveral()) return name.apply(path) + ": " + message;
        if (hasPlaceholders()) return render(name);
        return list(parameters.stream().map(name).toList()) + ": " + message;
    }

    /** The message with its placeholders replaced, each parameter named by {@code name}. */
    public String render(Function<String, String> name) {
        Matcher m = PLACEHOLDER.matcher(message);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String token = m.group(1);
            String replacement = switch (token) {
                case "parameters", "parameters:or" -> list(parameters.stream().map(name).toList());
                case "parameters:and" -> listAnd(parameters.stream().map(name).toList());
                default -> parameters.contains(token) ? name.apply(token) : m.group();
            };
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** The message with the parameters named as they are: what REST sends in {@code details}. */
    public String plainMessage() {
        return render(Function.identity());
    }

    /** {@code path: message}, as the error message lists it. */
    @Override public String toString() {
        return line(Function.identity());
    }
}
