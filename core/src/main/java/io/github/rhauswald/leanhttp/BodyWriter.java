package io.github.rhauswald.leanhttp;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Writes an answer's body while it is sent. If the client breaks off, {@code out} throws an {@link IOException}
 * into this code, so the writer knows how far it got.
 */
@FunctionalInterface
public interface BodyWriter {
    void writeTo(OutputStream out) throws IOException;
}
