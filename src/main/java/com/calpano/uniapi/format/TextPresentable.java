package com.calpano.uniapi.format;

/**
 * A result value that knows how a person should see it. uni-api uses {@link #toText(TextOutput)} for the text
 * view, the CLI's default, in place of the generic view and of a declared
 * {@link com.calpano.uniapi.model.core.TextView}. JSON and every other format still render the value.
 *
 * <p>A view that draws decoration beyond ASCII (tree glyphs {@code ▼ └─ ⏺}, arrows, an ellipsis) should implement
 * {@link #toText(TextOutput)} and pick it by {@link TextOutput#canEncode} or {@link TextOutput#pick}: {@code v} and
 * {@code +-} where the output cannot hold it. The CLI refuses text that standard output's charset cannot hold where
 * standard output is no terminal ({@code LC_ALL=C adir listDir | grep x}); with decoration picked so, only the data
 * itself can be refused. Decided 2026-12-12 (round-34 feedback).
 *
 * <p>Only values an executor returns in-process can present themselves; a value that comes over the
 * wire, from {@link com.calpano.uniapi.executor.RemoteRestExecutor}, is JSON and uses the declared view.
 */
public interface TextPresentable {

    /**
     * The text view of this value for {@code output}: its audience and its charset. By default
     * {@link #toText(ResultRenderer.Audience)}, so that a value that implements only that keeps working.
     */
    default String toText(TextOutput output) {
        return toText(output.audience());
    }

    /** The text view of this value; by default its {@code toString()}. See {@link #toText(TextOutput)}. */
    default String toText(ResultRenderer.Audience audience) {
        return toString();
    }
}
