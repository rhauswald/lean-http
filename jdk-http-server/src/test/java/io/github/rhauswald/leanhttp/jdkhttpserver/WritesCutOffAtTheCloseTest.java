package io.github.rhauswald.leanhttp.jdkhttpserver;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The interrupt that ends a write at the close must never reach a thread outside a write: there it would land in
 * whatever the application does between two writes, such as a commit to a database.
 */
class WritesCutOffAtTheCloseTest {

    @Test
    void r11_a_thread_that_is_not_writing_at_the_close_is_not_interrupted_and_its_next_write_ends_at_once()
            throws Exception {
        WritesCutOffAtTheClose writes = new WritesCutOffAtTheClose();
        OutputStream body = writes.cutOffAtTheClose(new ConnectionThatNeverTakesMore());
        CountDownLatch betweenTwoWrites = new CountDownLatch(1);
        CountDownLatch serverClosed = new CountDownLatch(1);
        CompletableFuture<String> seen = new CompletableFuture<>();
        Thread answering = Thread.ofVirtual().start(() -> {
            try {
                body.write(new byte[10]);
                betweenTwoWrites.countDown();
                serverClosed.await();
                boolean interruptedOutsideTheWrite = Thread.currentThread().isInterrupted();
                try {
                    body.write(new byte[10]);
                    seen.complete("written");
                } catch (InterruptedIOException cutOff) {
                    seen.complete("interrupted outside the write: " + interruptedOutsideTheWrite
                            + ", cut off in the write, interrupted afterwards: "
                            + Thread.currentThread().isInterrupted());
                }
            } catch (Exception unexpected) {
                seen.completeExceptionally(unexpected);
            }
        });
        betweenTwoWrites.await();

        writes.cutOffEveryWrite();
        serverClosed.countDown();

        assertEquals("interrupted outside the write: false, cut off in the write, interrupted afterwards: false",
                seen.get(20, TimeUnit.SECONDS));
        answering.join();
    }

    @Test
    void r11_a_write_that_waits_for_the_client_is_ended_at_the_close_and_leaves_no_interrupt_behind()
            throws Exception {
        WritesCutOffAtTheClose writes = new WritesCutOffAtTheClose();
        ConnectionThatNeverTakesMore connection = new ConnectionThatNeverTakesMore();
        OutputStream body = writes.cutOffAtTheClose(connection);
        CompletableFuture<String> seen = new CompletableFuture<>();
        Thread answering = Thread.ofVirtual().start(() -> {
            try {
                body.write(new byte[10]);
                body.write(new byte[10]);
                seen.complete("written");
            } catch (InterruptedIOException cutOff) {
                seen.complete("cut off, interrupted afterwards: " + Thread.currentThread().isInterrupted());
            } catch (IOException unexpected) {
                seen.completeExceptionally(unexpected);
            }
        });
        connection.awaitAWriteThatWaits();

        writes.cutOffEveryWrite();

        assertEquals("cut off, interrupted afterwards: false", seen.get(20, TimeUnit.SECONDS));
        answering.join();
    }

    @Test
    void r11_an_interrupt_the_application_gave_its_own_thread_is_left_alone_while_nothing_is_cut_off()
            throws Exception {
        WritesCutOffAtTheClose writes = new WritesCutOffAtTheClose();
        ByteArrayOutputStream connection = new ByteArrayOutputStream();
        OutputStream body = writes.cutOffAtTheClose(connection);
        CompletableFuture<String> seen = new CompletableFuture<>();

        Thread answering = Thread.ofVirtual().start(() -> {
            try {
                Thread.currentThread().interrupt();
                body.write(new byte[10]);
                seen.complete("written, interrupted afterwards: " + Thread.currentThread().isInterrupted());
            } catch (IOException unexpected) {
                seen.completeExceptionally(unexpected);
            }
        });

        assertEquals("written, interrupted afterwards: true", seen.get(20, TimeUnit.SECONDS));
        assertEquals(10, connection.size());
        answering.join();
    }

    @Test
    void r11_a_cut_off_write_keeps_the_interrupt_the_application_gave_its_own_thread_before() throws Exception {
        WritesCutOffAtTheClose writes = new WritesCutOffAtTheClose();
        OutputStream body = writes.cutOffAtTheClose(new ByteArrayOutputStream());
        CompletableFuture<String> seen = new CompletableFuture<>();
        writes.cutOffEveryWrite();

        Thread answering = Thread.ofVirtual().start(() -> {
            try {
                Thread.currentThread().interrupt();
                body.write(new byte[10]);
                seen.complete("written");
            } catch (InterruptedIOException cutOff) {
                seen.complete("cut off, interrupted afterwards: " + Thread.currentThread().isInterrupted());
            } catch (IOException unexpected) {
                seen.completeExceptionally(unexpected);
            }
        });

        assertEquals("cut off, interrupted afterwards: true", seen.get(20, TimeUnit.SECONDS));
        answering.join();
    }

    /**
     * Takes the first write and waits in every later one until it is interrupted, as a connection whose client
     * stopped reading.
     */
    private static final class ConnectionThatNeverTakesMore extends OutputStream {
        private final CountDownLatch aWriteWaits = new CountDownLatch(1);
        private boolean firstTaken;

        @Override
        public void write(int oneByte) throws IOException {
            write(new byte[] {(byte) oneByte}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            if (!firstTaken) {
                firstTaken = true;
                return;
            }
            aWriteWaits.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("closed by the interrupt", interrupted);
            }
        }

        void awaitAWriteThatWaits() throws InterruptedException {
            assertTrue(aWriteWaits.await(20, TimeUnit.SECONDS));
        }
    }
}
