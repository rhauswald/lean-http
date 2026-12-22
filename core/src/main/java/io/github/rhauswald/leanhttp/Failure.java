package io.github.rhauswald.leanhttp;

/** A failure reported to the {@link FailureReporter}. */
public record Failure(Request request, Throwable exception, Kind kind) {

    public enum Kind {
        /** An exception answered by a mapper registered for its type, including the framework's 400 to 413. */
        ANSWERED_BY_ITS_MAPPER,
        /** An exception no mapper was registered for, answered by the default. */
        ANSWERED_BY_DEFAULT,
        /** A streamed answer could not be written completely, for example because the client broke off. */
        WHILE_WRITING_ANSWER,
        /** A mapper or an after-call hook threw. */
        IN_MAPPER_OR_OBSERVER
    }
}
