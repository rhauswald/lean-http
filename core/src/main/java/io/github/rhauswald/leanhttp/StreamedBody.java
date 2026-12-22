package io.github.rhauswald.leanhttp;

import java.util.OptionalLong;

/** What a function of a feature returns on a route that {@code returningStream()}: a body written while sent. */
public record StreamedBody(String contentType, OptionalLong length, BodyWriter writer) {

    public static StreamedBody ofLength(String contentType, long length, BodyWriter writer) {
        return new StreamedBody(contentType, OptionalLong.of(length), writer);
    }

    public static StreamedBody ofUnknownLength(String contentType, BodyWriter writer) {
        return new StreamedBody(contentType, OptionalLong.empty(), writer);
    }
}
