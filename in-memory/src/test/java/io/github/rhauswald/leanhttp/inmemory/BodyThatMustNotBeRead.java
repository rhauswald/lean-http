package io.github.rhauswald.leanhttp.inmemory;

import java.io.InputStream;

/** A request body that fails the test as soon as anything reads it. */
final class BodyThatMustNotBeRead extends InputStream {
    @Override
    public int read() {
        throw new AssertionError("the body was read");
    }

    @Override
    public int read(byte[] buffer, int offset, int length) {
        throw new AssertionError("the body was read");
    }
}
