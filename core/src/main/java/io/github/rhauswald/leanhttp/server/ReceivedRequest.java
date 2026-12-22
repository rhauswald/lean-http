package io.github.rhauswald.leanhttp.server;

import io.github.rhauswald.leanhttp.Headers;

import java.io.InputStream;
import java.net.InetSocketAddress;

/**
 * What a server hands over: the request as received.
 *
 * @param rawPath  the path, still percent-encoded
 * @param rawQuery the query without {@code ?}, still encoded; empty if there is none
 * @param body     the body, untouched; the server closes it after the answer is written
 */
public record ReceivedRequest(String method,
                              String rawPath,
                              String rawQuery,
                              Headers headers,
                              InputStream body,
                              InetSocketAddress sender) {
}
