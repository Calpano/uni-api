package com.calpano.uniapi.model;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.PositionalParam;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where an operation lives over HTTP: its method, its path template, and where each parameter goes.
 * An operation without a declared path gets one derived from its name; see doc/features/original-paths.adoc.
 */
public final class HttpPaths {

    /** One path segment: literal text and {@code {variable}}s, no {@code /}, {@code ?} or {@code #}. */
    private static final Pattern VARIABLE = Pattern.compile("\\{([^{}/]*)}");

    private HttpPaths() {}

    /** The method: the declared one, else {@code POST}. */
    public static HttpMethod methodOf(Operation op) {
        return op.httpMethod() != null ? op.httpMethod() : HttpMethod.POST;
    }

    /** The path: the declared one, else {@code /{name}} and a {@code /{param}} for each path parameter. */
    public static String pathOf(Operation op) {
        if (op.path() != null) return op.path();
        StringBuilder path = new StringBuilder("/").append(op.name());
        op.params().stream()
                .filter(p -> bindingOf(p) == ParameterBinding.PATH)
                .forEach(p -> path.append("/{").append(p.name()).append("}"));
        return path.toString();
    }

    /** The binding: the declared one; else {@code PATH} for a positional parameter and {@code QUERY} for others. */
    public static ParameterBinding bindingOf(Parameter p) {
        if (p.binding() != null) return p.binding();
        if (p instanceof PositionalParam) return ParameterBinding.PATH;
        return ParameterBinding.QUERY;
    }

    /**
     * The variables of a path template, in order.
     *
     * @throws IllegalArgumentException if the template is not one: it must start with {@code /},
     *                                  have no query or fragment, pair its braces, and name each variable once
     */
    public static List<String> variables(String template) {
        if (!template.startsWith("/"))
            throw new IllegalArgumentException("Path '" + template + "' must start with '/'");
        if (template.contains("?") || template.contains("#"))
            throw new IllegalArgumentException("Path '" + template + "' must not have a query or fragment");
        Set<String> vars = new LinkedHashSet<>();
        Matcher m = VARIABLE.matcher(template);
        StringBuilder rest = new StringBuilder();
        int last = 0;
        while (m.find()) {
            rest.append(template, last, m.start());
            last = m.end();
            String name = m.group(1);
            if (name.isBlank())
                throw new IllegalArgumentException("Path '" + template + "' has an empty variable '{}'");
            if (!vars.add(name))
                throw new IllegalArgumentException("Path '" + template + "' names variable '" + name + "' twice");
        }
        rest.append(template.substring(last));
        if (rest.indexOf("{") >= 0 || rest.indexOf("}") >= 0)
            throw new IllegalArgumentException("Path '" + template + "' has unpaired braces");
        return List.copyOf(vars);
    }

    /** The template with its variable names left out: equal shapes are the same route. */
    public static String shape(String template) {
        return VARIABLE.matcher(template).replaceAll("{}");
    }

    /**
     * Checks the paths of all operations: each declared path is a template whose variables are
     * exactly the operation's path parameters, and no two operations share a method and a shape.
     */
    static void check(ApiDefinition def) {
        List<Operation> ops = new ArrayList<>();
        collect(def.operations(), def.groups(), ops);
        Map<String, Operation> routes = new HashMap<>();
        for (Operation op : ops) {
            if (op.path() != null) checkVariables(op);
            String route = methodOf(op) + " " + shape(pathOf(op));
            Operation other = routes.putIfAbsent(route, op);
            if (other != null)
                throw new IllegalArgumentException("Operations '" + other.name() + "' and '" + op.name()
                        + "' are both " + methodOf(op) + " " + pathOf(other)
                        + (pathOf(other).equals(pathOf(op)) ? "" : " (as " + pathOf(op) + ")"));
        }
    }

    private static void checkVariables(Operation op) {
        List<String> vars;
        try {
            vars = variables(op.path());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Operation '" + op.name() + "': " + e.getMessage(), e);
        }
        Set<String> pathParams = new LinkedHashSet<>();
        for (Parameter p : op.params()) if (bindingOf(p) == ParameterBinding.PATH) pathParams.add(p.name());
        for (String v : vars)
            if (!pathParams.contains(v))
                throw new IllegalArgumentException("Operation '" + op.name() + "': path " + op.path()
                        + " has variable '" + v + "', but no path parameter of that name");
        for (String p : pathParams)
            if (!vars.contains(p))
                throw new IllegalArgumentException("Operation '" + op.name() + "': path parameter '" + p
                        + "' is not in its path " + op.path()
                        + "; add it as {" + p + "}, or bind the parameter to QUERY, HEADER or BODY");
    }

    private static void collect(List<Operation> ops, List<OperationGroup> groups, List<Operation> into) {
        into.addAll(ops);
        for (OperationGroup g : groups) collect(g.operations(), g.nested(), into);
    }
}
