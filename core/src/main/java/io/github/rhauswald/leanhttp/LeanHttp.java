package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.server.ReceivedRequest;
import io.github.rhauswald.leanhttp.server.RequestProcessor;

/**
 * A configured application: hand it a received request, get the answer. Built once, immutable, safe to share
 * between threads.
 *
 * @param <I> the type of the callers' identities, chosen by the application
 */
public final class LeanHttp<I> implements RequestProcessor {
    private final Processing<I> processing;

    LeanHttp(Processing<I> processing) {
        this.processing = processing;
    }

    /** Starts a configuration whose authenticators identify callers as {@code callerType}. */
    public static <I> Configuration<I> forCallersOfType(Class<I> callerType) {
        return new Configuration<>();
    }

    @Override
    public Answer answerTo(ReceivedRequest request) {
        return processing.answerTo(request);
    }
}
