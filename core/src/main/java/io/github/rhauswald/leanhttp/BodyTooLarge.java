package io.github.rhauswald.leanhttp;

/** A mapped request body over the size cap. Answered 413 by default. */
public final class BodyTooLarge extends Exception {
    public BodyTooLarge(String message) {
        super(message);
    }

    public BodyTooLarge(String message, Throwable cause) {
        super(message, cause);
    }
}
