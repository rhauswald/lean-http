package io.github.rhauswald.leanhttp;

/** No route answers the request. Answered 404 by default. */
public final class RouteNotFound extends Exception {
    public RouteNotFound(String message) {
        super(message);
    }

    public RouteNotFound(String message, Throwable cause) {
        super(message, cause);
    }
}
