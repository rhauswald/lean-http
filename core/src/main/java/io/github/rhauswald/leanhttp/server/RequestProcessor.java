package io.github.rhauswald.leanhttp.server;

import io.github.rhauswald.leanhttp.Answer;

/**
 * What a server calls for every request. The server then sends the answer's status and headers and writes its
 * body with {@code answer.body().writeTo(out)}; an {@code IOException} from that write has already been reported,
 * so the server only closes the connection.
 */
@FunctionalInterface
public interface RequestProcessor {
    Answer answerTo(ReceivedRequest request);
}
