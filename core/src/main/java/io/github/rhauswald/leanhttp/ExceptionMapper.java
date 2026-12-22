package io.github.rhauswald.leanhttp;

/** Builds the answer for an exception of type {@code E}. */
@FunctionalInterface
public interface ExceptionMapper<E extends Exception> {
    Answer answerFor(E exception, Request request) throws Exception;
}
