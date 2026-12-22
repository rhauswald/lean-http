package io.github.rhauswald.leanhttp.internal;

import io.github.rhauswald.leanhttp.BodyNotUnderstood;
import io.github.rhauswald.leanhttp.BodyTooLarge;
import io.github.rhauswald.leanhttp.Request;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Locale;
import java.util.Optional;

/** Reads a whole body as text, refusing it once it is over the cap; never reads more than the cap plus one byte. */
public final class CappedBodyReading {
    private CappedBodyReading() {
    }

    public static String readText(InputStream body, int capInBytes, Request request)
            throws IOException, BodyTooLarge, BodyNotUnderstood {
        Optional<Long> declaredLength = request.header("Content-Length").flatMap(CappedBodyReading::parseLength);
        if (declaredLength.isPresent() && declaredLength.get() > capInBytes) {
            throw tooLarge(capInBytes);
        }
        byte[] bytes = body.readNBytes(capInBytes + 1);
        if (bytes.length > capInBytes) {
            throw tooLarge(capInBytes);
        }
        Charset charset = charsetOf(request.header("Content-Type"));
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException malformed) {
            throw new BodyNotUnderstood("The body is not valid " + charset.name(), malformed);
        }
    }

    private static BodyTooLarge tooLarge(int capInBytes) {
        return new BodyTooLarge("The body is larger than " + capInBytes + " bytes");
    }

    private static Optional<Long> parseLength(String value) {
        try {
            return Optional.of(Long.parseLong(value.strip()));
        } catch (NumberFormatException notANumber) {
            return Optional.empty();
        }
    }

    private static Charset charsetOf(Optional<String> contentType) throws BodyNotUnderstood {
        if (contentType.isEmpty()) {
            return StandardCharsets.UTF_8;
        }
        for (String parameter : contentType.get().split(";")) {
            String trimmed = parameter.strip();
            if (trimmed.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                String name = trimmed.substring("charset=".length()).replace("\"", "");
                try {
                    return Charset.forName(name);
                } catch (IllegalCharsetNameException | UnsupportedCharsetException unknown) {
                    throw new BodyNotUnderstood("Unknown charset " + name, unknown);
                }
            }
        }
        return StandardCharsets.UTF_8;
    }
}
