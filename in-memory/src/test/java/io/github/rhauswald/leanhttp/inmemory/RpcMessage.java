package io.github.rhauswald.leanhttp.inmemory;

import java.util.concurrent.atomic.AtomicInteger;

/** A toy message for routing by a key in the body: the first line names the function, the rest is its argument. */
record RpcMessage(String function, String argument) {
    static final AtomicInteger PARSED = new AtomicInteger();

    static RpcMessage parse(String text) {
        PARSED.incrementAndGet();
        int newline = text.indexOf('\n');
        if (newline < 0) {
            throw new IllegalArgumentException("No function line");
        }
        return new RpcMessage(text.substring(0, newline), text.substring(newline + 1));
    }
}
