package com.calpano.uniapi.adapter;

import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The text of a request body, decoded strictly: bytes that are not valid in the charset the request names (UTF-8 where
 * it names none) are refused, where a decoder that replaces them with U+FFFD turned {@code {"q":"caf\xe9"}} into the
 * query {@code "caf<U+FFFD>"} and the call answered 200 with what was not asked. Decided 2026-12-12 (round-29 feedback):
 * REST answers {@code 400 BAD_ARGUMENT}, {@code The body is not valid UTF-8 (byte 10); send UTF-8, or name its
 * charset}; MCP {@code -32700 Parse error: the request is not valid UTF-8 (byte 10)}. A body in another charset that
 * the request names ({@code charset=ISO-8859-1}) is decoded in it.
 */
public final class BodyText {

    private BodyText() {}

    /** A body that cannot be decoded: where, counted in bytes from 1, and in which charset. */
    public static final class Undecodable extends IllegalArgumentException {
        private final String charset;
        private final int byteNumber;

        Undecodable(String message, String charset, int byteNumber) {
            super(message, null);
            this.charset = charset;
            this.byteNumber = byteNumber;
        }

        /** The charset the body was decoded in, {@code UTF-8} unless the request named another. */
        public String charset() { return charset; }

        /** The first byte that is not valid, counted from 1; 0 where the charset itself is not known. */
        public int byteNumber() { return byteNumber; }

        /** {@code Parse error: the request is not valid UTF-8 (byte 10)}, MCP's words. */
        public String parseError() {
            return byteNumber == 0 ? "Parse error: the request's charset " + charset + " is not known; send UTF-8"
                    : "Parse error: the request is not valid " + charset + " (byte " + byteNumber + ")";
        }
    }

    /**
     * The body as text, in {@code charsetName} (UTF-8 where null or blank), decoded strictly.
     *
     * @throws Undecodable where a byte is not valid in it, or the charset is not known; its message is REST's,
     *                     {@code The body is not valid UTF-8 (byte 10); send UTF-8, or name its charset}
     */
    public static String decode(byte[] bytes, @Nullable String charsetName) {
        Charset charset;
        if (charsetName == null || charsetName.isBlank()) {
            charset = StandardCharsets.UTF_8;
        } else {
            try {
                charset = Charset.forName(charsetName.strip());
            } catch (RuntimeException unknown) {
                String shown = com.calpano.uniapi.validation.ArgumentValidator.show(charsetName.strip());
                throw new Undecodable("The body's charset " + shown + " is not known; send UTF-8", shown, 0);
            }
        }
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer in = ByteBuffer.wrap(bytes);
        CharBuffer out = CharBuffer.allocate((int) Math.ceil(bytes.length * (double) decoder.maxCharsPerByte()) + 16);
        CoderResult result = decoder.decode(in, out, true);
        if (!result.isError()) result = decoder.flush(out);
        if (result.isError()) {
            boolean utf8 = charset.equals(StandardCharsets.UTF_8);
            String name = utf8 ? "UTF-8" : charset.name();
            int at = in.position() + 1;
            throw new Undecodable("The body is not valid " + name + " (byte " + at + ")"
                    + (utf8 ? "; send UTF-8, or name its charset" : ""), name, at);
        }
        if (result.isOverflow()) {
            // not expected: maxCharsPerByte bounds it; decoded the plain way, strictly
            try {
                return decoder.reset().decode(ByteBuffer.wrap(bytes)).toString();
            } catch (CharacterCodingException e) {
                throw new Undecodable("The body is not valid " + charset.name(), charset.name(), 1);
            }
        }
        out.flip();
        return out.toString();
    }

    /**
     * The {@code charset} parameter of a {@code Content-Type} value, unquoted; null where it names none (or there is
     * no such header).
     */
    public static @Nullable String charsetOf(@Nullable String contentType) {
        if (contentType == null) return null;
        String[] parts = contentType.split(";");
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i].strip();
            int eq = p.indexOf('=');
            if (eq < 0 || !p.substring(0, eq).strip().toLowerCase(Locale.ROOT).equals("charset")) continue;
            String v = p.substring(eq + 1).strip();
            if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length() - 1);
            return v.isBlank() ? null : v;
        }
        return null;
    }

    /** The body of a Javalin request, in the charset its {@code Content-Type} names (UTF-8 where none), strictly. */
    public static String of(io.javalin.http.Context ctx) {
        return decode(ctx.bodyAsBytes(), charsetOf(ctx.header("Content-Type")));
    }
}
