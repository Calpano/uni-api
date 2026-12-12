package com.calpano.uniapi.format;

import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Where a text view goes: to whom ({@link #audience()}) and in which charset ({@link #charset()}), so that a
 * {@link TextPresentable} can draw its decoration (tree glyphs {@code ▼ └─}, arrows, an ellipsis) in characters the
 * output can hold, {@code v} and {@code +-} where it cannot.
 *
 * <p>The CLI gives the charset of standard output ({@link com.calpano.uniapi.adapter.cli.UniApiCliRunner#forSystem},
 * {@link com.calpano.uniapi.adapter.cli.UniApiCliRunner#outputCharset}): US-ASCII under {@code LC_ALL=C}. REST, MCP
 * and a runner on a {@code StringWriter} give UTF-8, which holds every character. Where standard output is no
 * terminal, the CLI refuses text with a character its charset cannot hold ({@code RESULT_FORMAT}); a view that picks
 * its decoration here leaves that refusal to the data itself.
 *
 * <p>Decided 2026-12-12 (round-34 feedback): adir's {@code listDir} views drew {@code ▼} under {@code LC_ALL=C}, and an
 * all-ASCII directory listing was refused, exit 1, since a view was not told the output's charset. Rejected: a charset
 * in {@link ResultRenderer.Audience}, an enum whose constants a project compares and switches on.
 *
 * @param audience a person at a terminal, or a program
 * @param charset  the charset the text is written in
 */
public record TextOutput(ResultRenderer.Audience audience, Charset charset) {

    public TextOutput {
        Objects.requireNonNull(audience, "audience");
        Objects.requireNonNull(charset, "charset");
    }

    /** Output in UTF-8, as REST and MCP write it. */
    public static TextOutput utf8(ResultRenderer.Audience audience) {
        return new TextOutput(audience, StandardCharsets.UTF_8);
    }

    /** Whether a person at a terminal reads it. */
    public boolean isTerminal() {
        return audience == ResultRenderer.Audience.TERMINAL;
    }

    /** Whether the charset is a UTF, which holds every character. */
    public boolean isUnicode() {
        return charset.name().startsWith("UTF-");
    }

    /** Whether the charset holds {@code c}; half of a surrogate pair it never does. */
    public boolean canEncode(char c) {
        if (Character.isSurrogate(c)) return false;
        return c < 0x80 || isUnicode() || charset.newEncoder().canEncode(c);
    }

    /** Whether the charset holds each character of {@code text}; half of a surrogate pair it never does. */
    public boolean canEncode(CharSequence text) {
        String s = text.toString();
        CharsetEncoder encoder = null;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int n = Character.charCount(cp);
            if (Character.isSurrogate(s.charAt(i)) && n == 1) return false;
            if (cp >= 0x80 && !isUnicode()) {
                if (encoder == null) encoder = charset.newEncoder();
                if (!encoder.canEncode(s.substring(i, i + n))) return false;
            }
            i += n;
        }
        return true;
    }

    /** {@code preferred} where the charset holds it, else {@code fallback}: {@code pick("▼ ", "v ")}. */
    public String pick(String preferred, String fallback) {
        return canEncode(preferred) ? preferred : fallback;
    }
}
