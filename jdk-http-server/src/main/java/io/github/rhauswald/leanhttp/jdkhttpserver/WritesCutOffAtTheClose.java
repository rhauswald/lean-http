package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;

/**
 * Ends the writes of answers to the network when the server closes: the head, a body held in memory, a stream.
 * Over HTTPS the JDK's server closes a connection only after it got the lock that a write to that connection
 * holds; a client that stopped reading a long answer would hold the close for good. A thread is interrupted only
 * while it is inside a write to the network, which closes the connection under the write; never while the
 * application does anything else, such as reading a database or a file.
 */
final class WritesCutOffAtTheClose {
    /** The threads inside a write now, and those among them that were interrupted here. */
    private final Set<Thread> threadsWritingNow = new HashSet<>();
    private final Set<Thread> threadsCutOff = new HashSet<>();
    private boolean cutsOffEveryWrite;

    interface WriteToTheNetwork {
        void run() throws IOException;
    }

    /** Every write under way is ended, and every write begun later ends at once. */
    synchronized void cutOffEveryWrite() {
        cutsOffEveryWrite = true;
        threadsWritingNow.forEach(this::cutOff);
    }

    void cutOffAtTheClose(WriteToTheNetwork write) throws IOException {
        boolean interruptedByTheApplicationBefore = writingBegins();
        try {
            write.run();
        } finally {
            writingEnded(interruptedByTheApplicationBefore);
        }
    }

    OutputStream cutOffAtTheClose(OutputStream body) {
        return new BodyCutOffAtTheClose(body);
    }

    private synchronized boolean writingBegins() {
        Thread writing = Thread.currentThread();
        boolean interruptedByTheApplicationBefore = writing.isInterrupted();
        threadsWritingNow.add(writing);
        if (cutsOffEveryWrite) {
            cutOff(writing);
        }
        return interruptedByTheApplicationBefore;
    }

    private void cutOff(Thread writing) {
        threadsCutOff.add(writing);
        writing.interrupt();
    }

    /**
     * An interrupt from here can arrive just after the write returned; once the thread is no longer listed none
     * can, so the flag is cleared here and nothing after the write meets it. An interrupt the application gave
     * its own thread is not from here: it stays, and without a cut-off nothing is thrown for it.
     */
    private void writingEnded(boolean interruptedByTheApplicationBefore) throws IOException {
        boolean cutOff;
        synchronized (this) {
            threadsWritingNow.remove(Thread.currentThread());
            cutOff = threadsCutOff.remove(Thread.currentThread());
        }
        if (cutOff) {
            if (!interruptedByTheApplicationBefore) {
                Thread.interrupted();
            }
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
            cutOffAtTheClose(() -> out.write(bytes, offset, length));
        }

        @Override
        public void flush() throws IOException {
            cutOffAtTheClose(() -> out.flush());
        }

        /** Writes the end of the answer. */
        @Override
        public void close() throws IOException {
            cutOffAtTheClose(() -> out.close());
        }
    }
}
