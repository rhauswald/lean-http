package io.github.rhauswald.leanhttp.access;

import io.github.rhauswald.leanhttp.Request;

import java.util.Optional;
import java.util.function.Function;

/** Authenticators that hand one value of the request to the application's {@link CallerLookup}. */
public final class Authenticators {
    private static final String BEARER_PREFIX = "Bearer ";

    private Authenticators() {
    }

    public static <I> Authenticator<I> byHeader(String headerName, CallerLookup<I> lookup) {
        return byValue(request -> request.header(headerName), lookup);
    }

    /** Looks up the token of an {@code Authorization: Bearer <token>} header. */
    public static <I> Authenticator<I> byBearerToken(CallerLookup<I> lookup) {
        return byValue(request -> request.header("Authorization")
                .filter(value -> value.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length()))
                .map(value -> value.substring(BEARER_PREFIX.length()).strip()), lookup);
    }

    public static <I> Authenticator<I> byPathPart(String partName, CallerLookup<I> lookup) {
        return byValue(request -> request.pathPart(partName), lookup);
    }

    public static <I> Authenticator<I> byQueryParameter(String parameterName, CallerLookup<I> lookup) {
        return byValue(request -> request.queryParameter(parameterName), lookup);
    }

    private static <I> Authenticator<I> byValue(Function<Request, Optional<String>> valueOf, CallerLookup<I> lookup) {
        return request -> {
            Optional<String> value = valueOf.apply(request);
            if (value.isEmpty()) {
                return Identification.notIdentified();
            }
            Optional<I> caller = lookup.findCaller(value.get());
            return caller.<Identification<I>>map(Identification::identified).orElseGet(Identification::notIdentified);
        };
    }
}
