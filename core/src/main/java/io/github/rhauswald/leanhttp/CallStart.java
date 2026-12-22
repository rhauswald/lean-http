package io.github.rhauswald.leanhttp;

import java.util.Optional;

/**
 * A call about to happen.
 *
 * @param route the route as registered, for example {@code GET /orders/<id>}
 * @param key   the key, on an address routed by a key in the body
 */
public record CallStart<I>(String route, Optional<String> key, Optional<I> caller, Request request) {
}
