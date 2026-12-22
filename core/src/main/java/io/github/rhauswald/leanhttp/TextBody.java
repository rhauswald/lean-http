package io.github.rhauswald.leanhttp;

/** A body as text, sent encoded in UTF-8. */
public record TextBody(String contentType, String text) {
}
