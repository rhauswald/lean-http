package io.github.rhauswald.leanhttp.access;

import io.github.rhauswald.leanhttp.Request;

import java.util.function.Predicate;

/**
 * Finds out who is asking. Authenticators are asked in the order they were registered; the first identity wins.
 * To refuse with its own failure (for example "too many wrong tries"), an authenticator throws; the exception is
 * mapped like any other.
 */
@FunctionalInterface
public interface Authenticator<I> {

    Identification<I> identify(Request request) throws Exception;

    /** This authenticator, asked only for requests that {@code applies} accepts. */
    default Authenticator<I> onlyWhen(Predicate<Request> applies) {
        return request -> applies.test(request) ? identify(request) : Identification.notIdentified();
    }

    /** This authenticator, asked only for {@code pathPrefix} itself and paths below it. */
    default Authenticator<I> onlyUnderPath(String pathPrefix) {
        String withoutTrailingSlash = pathPrefix.endsWith("/")
                ? pathPrefix.substring(0, pathPrefix.length() - 1)
                : pathPrefix;
        return onlyWhen(request -> request.path().equals(withoutTrailingSlash)
                || request.path().startsWith(withoutTrailingSlash + "/"));
    }
}
