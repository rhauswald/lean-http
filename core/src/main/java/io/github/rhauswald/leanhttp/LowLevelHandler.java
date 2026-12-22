package io.github.rhauswald.leanhttp;

/**
 * Answers a route with full access: the body as a stream, and any status, headers and body, including a body
 * written as a stream ({@link Answer#withStream}).
 */
@FunctionalInterface
public interface LowLevelHandler<I> {
    Answer answerTo(LowLevelRequest<I> request) throws Exception;
}
