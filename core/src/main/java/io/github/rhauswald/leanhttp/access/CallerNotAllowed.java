package io.github.rhauswald.leanhttp.access;

/** The identified caller may not use the route. Answered 403 by default; a feature may throw it too. */
public final class CallerNotAllowed extends Exception {
    public CallerNotAllowed(String message) {
        super(message);
    }
}
