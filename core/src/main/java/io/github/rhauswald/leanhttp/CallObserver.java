package io.github.rhauswald.leanhttp;

/**
 * Hooks around every call of a function or handler, for an audit trail or a history of calls. {@code afterCall}
 * is told about every request that found a route, including refused ones.
 */
public interface CallObserver<I> {

    /** Throwing prevents the call; the exception is mapped like any other. */
    default void beforeCall(CallStart<I> start) throws Exception {
    }

    /** Throwing changes nothing in the answer; the exception is reported. */
    default void afterCall(CallRecord<I> record) throws Exception {
    }
}
