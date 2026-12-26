package io.github.rhauswald.leanhttp.jdkhttpserver;

import com.sun.net.httpserver.HttpExchange;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The body of a request, which can tell whether all of it was read: its end was seen, or as many bytes were read
 * as its {@code Content-Length} declares. A request that declares no body is read to its end from the start.
 */
final class RequestBodyKnowingItsEnd extends FilterInputStream {
    private static final long IN_CHUNKS = -1;

    private final long declaredLength;
    private long bytesRead;
    private boolean endSeen;

    private RequestBodyKnowingItsEnd(InputStream body, long declaredLength) {
        super(body);
        this.declaredLength = declaredLength;
    }

    static RequestBodyKnowingItsEnd of(HttpExchange exchange) {
        return new RequestBodyKnowingItsEnd(exchange.getRequestBody(), declaredLengthOf(exchange));
    }

    private static long declaredLengthOf(HttpExchange exchange) {
        if (exchange.getRequestHeaders().containsKey("Transfer-Encoding")) {
            return IN_CHUNKS;
        }
        String declared = exchange.getRequestHeaders().getFirst("Content-Length");
        try {
            return declared == null ? 0 : Long.parseLong(declared.strip());
        } catch (NumberFormatException notANumber) {
            return IN_CHUNKS;
        }
    }

    boolean wasReadToItsEnd() {
        return endSeen || declaredLength != IN_CHUNKS && bytesRead >= declaredLength;
    }

    /**
     * Reads what has arrived of the rest and waits for nothing: only bytes the JDK's server holds already are
     * taken. Tells whether that was all of the request. Of a body in chunks nothing counts as arrived before
     * its first read.
     */
    boolean readRestThatHasArrived() {
        byte[] arrived = new byte[8 * 1024];
        try {
            while (!wasReadToItsEnd()) {
                int ready = available();
                if (ready <= 0) {
                    return false;
                }
                read(arrived, 0, Math.min(ready, arrived.length));
            }
            return true;
        } catch (IOException brokenOffOrClosedByTheApplication) {
            return false;
        }
    }

    @Override
    public int read() throws IOException {
        int next = super.read();
        if (next == -1) {
            endSeen = true;
        } else {
            bytesRead++;
        }
        return next;
    }

    @Override
    public int read(byte[] into, int offset, int length) throws IOException {
        int read = super.read(into, offset, length);
        if (read == -1) {
            endSeen = true;
        } else {
            bytesRead += read;
        }
        return read;
    }

    @Override
    public long skip(long bytes) throws IOException {
        long skipped = super.skip(bytes);
        bytesRead += skipped;
        return skipped;
    }

    @Override
    public boolean markSupported() {
        return false;
    }
}
