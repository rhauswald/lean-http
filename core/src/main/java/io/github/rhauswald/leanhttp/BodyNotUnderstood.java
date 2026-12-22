package io.github.rhauswald.leanhttp;

/** A request body that could not be turned into what the route wants. Answered 400 by default. */
public final class BodyNotUnderstood extends Exception {
    public BodyNotUnderstood(String message) {
        super(message);
    }

    public BodyNotUnderstood(String message, Throwable cause) {
        super(message, cause);
    }
}
