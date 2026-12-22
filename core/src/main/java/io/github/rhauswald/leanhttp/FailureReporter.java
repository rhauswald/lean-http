package io.github.rhauswald.leanhttp;

import java.lang.System.Logger.Level;

/** Where failures go; by default {@link System.Logger}. */
@FunctionalInterface
public interface FailureReporter {
    void report(Failure failure);

    /**
     * Logs to the {@link System.Logger} named {@code io.github.rhauswald.leanhttp}: unexpected failures as errors,
     * broken-off answers as information, mapped exceptions on debug level.
     */
    static FailureReporter toSystemLogger() {
        System.Logger logger = System.getLogger("io.github.rhauswald.leanhttp");
        return failure -> {
            Level level = switch (failure.kind()) {
                case ANSWERED_BY_DEFAULT, IN_MAPPER_OR_OBSERVER -> Level.ERROR;
                case WHILE_WRITING_ANSWER -> Level.INFO;
                case ANSWERED_BY_ITS_MAPPER -> Level.DEBUG;
            };
            logger.log(level, () -> failure.kind() + " for " + failure.request(), failure.exception());
        };
    }
}
