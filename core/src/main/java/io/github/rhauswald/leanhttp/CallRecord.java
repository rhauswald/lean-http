package io.github.rhauswald.leanhttp;

import java.time.Duration;
import java.util.Optional;

/** A call that ended; {@code duration} is zero for refused calls. */
public record CallRecord<I>(String route,
                            Optional<String> key,
                            Optional<I> caller,
                            Request request,
                            CallOutcome outcome,
                            Duration duration) {
}
