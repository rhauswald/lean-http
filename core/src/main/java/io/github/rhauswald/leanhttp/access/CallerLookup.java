package io.github.rhauswald.leanhttp.access;

import java.util.Optional;

/** The application's own lookup from a credential, for example a token, to the caller it belongs to. */
@FunctionalInterface
public interface CallerLookup<I> {
    Optional<I> findCaller(String credential) throws Exception;
}
