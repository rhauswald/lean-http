package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Headers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * An answer as a client would have received it.
 *
 * @param body         the bytes written, or none if the body went to a sink of the test's own
 * @param writeFailure the exception a streamed body was broken off with, if it was
 */
public record ReceivedAnswer(int status, Headers headers, byte[] body, Optional<IOException> writeFailure) {

    public ReceivedAnswer {
        body = body.clone();
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    public String bodyText() {
        return new String(body, StandardCharsets.UTF_8);
    }

    public Optional<String> header(String name) {
        return headers.first(name);
    }
}
