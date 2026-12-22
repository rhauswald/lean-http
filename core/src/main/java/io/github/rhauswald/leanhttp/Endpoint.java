package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.access.Rule;

import java.io.InputStream;
import java.util.Optional;

/** A checked route or key: its rule, its headers, and how it is called. */
record Endpoint<I>(String route, Optional<String> key, Rule<I> rule, Headers answerHeaders, Invocation<I> invocation) {

    @FunctionalInterface
    interface Invocation<I> {
        /** Reads the body as the route wants it; the returned call does the rest. */
        PreparedCall prepare(Request request, InputStream body, Optional<Object> parsedMessage, Optional<I> caller)
                throws Exception;
    }

    @FunctionalInterface
    interface PreparedCall {
        Answer call() throws Exception;
    }
}
