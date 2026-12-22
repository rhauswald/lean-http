package io.github.rhauswald.leanhttp;

import java.util.Optional;

/** A check before routing: an answer refuses the request, empty lets it go on. */
@FunctionalInterface
public interface RequestCheck {
    Optional<Answer> refusalOf(Request request) throws Exception;
}
