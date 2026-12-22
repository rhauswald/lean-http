package io.github.rhauswald.leanhttp;

import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;

/** An immutable answer: status, headers and body. */
public record Answer(int status, Headers headers, AnswerBody body) {

    public static Answer status(int status) {
        return new Answer(status, Headers.none(), new AnswerBody.Empty());
    }

    public Answer withHeader(String name, String value) {
        return new Answer(status, headers.replacing(name, value), body);
    }

    public Answer withHeaders(Headers moreHeaders) {
        return new Answer(status, moreHeaders.withFallback(headers), body);
    }

    /** This answer, plus every header of {@code fallback} it does not set itself. */
    public Answer withFallbackHeaders(Headers fallback) {
        return new Answer(status, headers.withFallback(fallback), body);
    }

    public Answer withText(String contentType, String text) {
        return withBytes(contentType, text.getBytes(StandardCharsets.UTF_8));
    }

    public Answer withBytes(String contentType, byte[] bytes) {
        return new Answer(status, headers.replacing("Content-Type", contentType), new AnswerBody.Bytes(bytes));
    }

    public Answer withStream(StreamedBody streamed) {
        return new Answer(status, headers.replacing("Content-Type", streamed.contentType()),
                new AnswerBody.Streamed(streamed.length(), streamed.writer()));
    }

    public Answer withStream(String contentType, OptionalLong length, BodyWriter writer) {
        return withStream(new StreamedBody(contentType, length, writer));
    }
}
