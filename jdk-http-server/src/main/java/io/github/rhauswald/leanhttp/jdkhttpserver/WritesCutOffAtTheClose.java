package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;

/**
 * Ends the writes of streamed answers when the server closes. Over HTTPS the JDK's server closes a connection
 * only after it got the lock that a write to that connection holds, on the thread that asked for the stop; a
 * client that stopped reading a long answer would hold the close for good. A thread is interrupted only while it
 * is inside a write to the network, which closes the connection under the write; never while the application does
 * anything else, such as reading a database or a file.
 */
final class WritesCutOffAtTheClose {
    private final Set<Thread> threadsWritingNow = new HashSet<>();
    private boolean closing;

    synchronized void cutOffEveryWrite() {
        closing = true;
        threadsWritingNow.forEach(Thread::interrupt);
    }

    OutputStream cutOffAtTheClose(OutputStream body) {
        return new BodyCutOffAtTheClose(body);
    }

    /**
     * Once the server closes, a write closes its connection at once instead of waiting for the client; so does
     * the end of the answer that closing the body writes.
     */
    private synchronized void writingBegins() {
        threadsWritingNow.add(Thread.currentThread());
        if (closing) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * An interrupt can arrive just after the write returned; once the thread is no longer listed none can, so the
     * flag is cleared here and nothing after the write meets it.
     */
    private void writingEnded() throws IOException {
        synchronized (this) {
            threadsWritingNow.remove(Thread.currentThread());
        }
        if (Thread.interrupted()) {
            throw new InterruptedIOException("the server closes");
        }
    }

    private final class BodyCutOffAtTheClose extends FilterOutputStream {

        private BodyCutOffAtTheClose(OutputStream body) {
            super(body);
        }

        @Override
        public void write(int oneByte) throws IOException {
            write(new byte[] {(byte) oneByte}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            writingBegins();
            try {
                out.write(bytes, offset, length);
            } finally {
                writingEnded();
            }
        }

        @Override
        public void flush() throws IOException {
            writingBegins();
            try {
                out.flush();
            } finally {
                writingEnded();
            }
        }

        @Override
        public void close() throws IOException {
            writingBegins();
            try {
                out.close();
            } finally {
                writingEnded();
            }
        }
    }
}
