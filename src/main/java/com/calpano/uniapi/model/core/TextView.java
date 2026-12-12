package com.calpano.uniapi.model.core;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * How a result looks to a person: the text view the CLI shows by default, and the {@code text/plain}
 * rendering wherever an operation offers it. Formats for programs, such as JSON, are not affected.
 * A value that implements {@link com.calpano.uniapi.format.TextPresentable} presents itself instead.
 * See {@code doc/features/cli-customisation.adoc}.
 *
 * @param kind    which view
 * @param path    for {@link Kind#TABLE}: where the array is, as dot-separated property names; empty for
 *                the result itself. Null for the other kinds.
 * @param columns for {@link Kind#TABLE} the columns, for {@link Kind#FIELDS} the fields, in order;
 *                empty for all of them
 */
public record TextView(Kind kind, @Nullable String path, List<String> columns) {

    public enum Kind {
        /**
         * An array of objects as a table. On a terminal it is aligned, with a header, and the other
         * scalar fields of the result are {@code key: value} lines above it; in a pipe it is only the
         * rows, tab-separated.
         */
        TABLE,
        /** An object as {@code key: value} lines of these fields; in a pipe {@code key<TAB>value}. */
        FIELDS,
        /** The whole value as JSON: pretty on a terminal, one line in a pipe. For nested documents. */
        JSON
    }

    public TextView {
        columns = columns == null ? List.of() : List.copyOf(columns);
        if (kind == Kind.TABLE && path == null) path = "";
        if (kind != Kind.TABLE) path = null;
        if (kind == Kind.JSON && !columns.isEmpty())
            throw new IllegalArgumentException("A JSON text view has no columns");
    }

    /** The array at {@code path} (empty for the result itself) as a table of {@code columns}, all if none. */
    public static TextView table(String path, String... columns) {
        return new TextView(Kind.TABLE, path, List.of(columns));
    }

    /** The result, an array, as a table of {@code columns}, all if none. */
    public static TextView table() {
        return new TextView(Kind.TABLE, "", List.of());
    }

    /** The result, an object, as {@code key: value} lines of {@code fields}, all if none. */
    public static TextView fields(String... fields) {
        return new TextView(Kind.FIELDS, null, List.of(fields));
    }

    /** The whole result as JSON. */
    public static TextView json() {
        return new TextView(Kind.JSON, null, List.of());
    }
}
