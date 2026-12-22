package io.github.rhauswald.leanhttp;

/** Takes the key that selects a function out of a parsed message. */
@FunctionalInterface
public interface KeyOfMessage<M> {
    String keyOf(M message) throws BodyNotUnderstood;
}
