package io.github.rhauswald.leanhttp.access;

import io.github.rhauswald.leanhttp.Headers;

/** What an {@link Authenticator} found out: an identity, possibly with headers for the answer, or nobody. */
public sealed interface Identification<I> {

    static <I> Identified<I> identified(I caller) {
        return new Identified<>(caller, Headers.none());
    }

    static <I> Identification<I> notIdentified() {
        return new NotIdentified<>();
    }

    /** @param addedToAnswer headers added to whatever this request is answered with, for example a renewed token */
    record Identified<I>(I caller, Headers addedToAnswer) implements Identification<I> {
        public Identified<I> addingToAnswer(String headerName, String value) {
            return new Identified<>(caller, addedToAnswer.adding(headerName, value));
        }
    }

    record NotIdentified<I>() implements Identification<I> {
    }
}
