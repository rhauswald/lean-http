package io.github.rhauswald.leanhttp.jdkhttpserver;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** A client that sends what a test tells it to, as slowly as the test likes, and notices when the server closes. */
final class SlowPeer implements AutoCloseable {
    private static final Duration PAUSE_BETWEEN_BYTES_SENT_SLOWLY = Duration.ofMillis(100);
    private static final Duration LONGEST_WAIT_FOR_AN_ANSWER = Duration.ofSeconds(60);

    private final Socket connection;
    private final long connectingStartedAtNanos;
    private final CompletableFuture<Duration> closedByTheServerAfter = new CompletableFuture<>();
    private boolean watchedForTheEnd;

    private SlowPeer(Socket connection, long connectingStartedAtNanos) {
        this.connection = connection;
        this.connectingStartedAtNanos = connectingStartedAtNanos;
    }

    /** Over plain TCP: for plain HTTP, or to send the beginning of a TLS handshake by hand. */
    static SlowPeer connectedTo(JdkHttpServer server) throws IOException {
        long startedAt = System.nanoTime();
        SlowPeer peer = new SlowPeer(new Socket(InetAddress.getLoopbackAddress(), server.address().getPort()),
                startedAt);
        peer.watchForTheEnd();
        return peer;
    }

    /** After a complete TLS handshake. Its end is watched only once asked for: until then the test reads answers. */
    static SlowPeer connectedOverTlsTo(JdkHttpServer server, SSLContext trustingTheServer) throws IOException {
        long startedAt = System.nanoTime();
        SSLSocket connection = (SSLSocket) trustingTheServer.getSocketFactory()
                .createSocket(InetAddress.getLoopbackAddress(), server.address().getPort());
        connection.startHandshake();
        return new SlowPeer(connection, startedAt);
    }

    void send(String text) throws IOException {
        send(text.getBytes(StandardCharsets.US_ASCII));
    }

    void send(byte[] bytes) throws IOException {
        connection.getOutputStream().write(bytes);
        connection.getOutputStream().flush();
    }

    void sendByteByByteUntilClosed(String text) {
        watchForTheEnd();
        Thread.ofVirtual().start(() -> {
            try {
                for (byte next : text.getBytes(StandardCharsets.US_ASCII)) {
                    if (closedByTheServerAfter.isDone()) {
                        return;
                    }
                    send(new byte[] {next});
                    Thread.sleep(PAUSE_BETWEEN_BYTES_SENT_SLOWLY);
                }
            } catch (IOException | InterruptedException closed) {
                // the server closed the connection, or the test ended
            }
        });
    }

    /** How long after connecting the server closed the connection. */
    Duration awaitClosedByTheServerWithin(Duration atMost) throws InterruptedException {
        watchForTheEnd();
        try {
            return closedByTheServerAfter.get(atMost.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException notClosed) {
            throw new AssertionError("The server did not close a slow connection within " + atMost);
        } catch (ExecutionException failed) {
            throw new AssertionError(failed.getCause());
        }
    }

    /** Reads an answer with a declared length and returns its first line. */
    String statusLineOfTheAnswer() throws IOException {
        connection.setSoTimeout((int) LONGEST_WAIT_FOR_AN_ANSWER.toMillis());
        InputStream fromTheServer = connection.getInputStream();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (!head.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
            int read = fromTheServer.read();
            assertNotEquals(-1, read, "the server ended the connection after: " + head);
            head.write(read);
        }
        String[] lines = head.toString(StandardCharsets.US_ASCII).split("\r\n");
        String length = Arrays.stream(lines).filter(line -> line.toLowerCase(Locale.ROOT)
                .startsWith("content-length:")).findFirst().orElse(null);
        assertNotNull(length, head.toString(StandardCharsets.US_ASCII));
        fromTheServer.readNBytes(Integer.parseInt(length.substring("content-length:".length()).strip()));
        return lines[0];
    }

    private synchronized void watchForTheEnd() {
        if (!watchedForTheEnd) {
            watchedForTheEnd = true;
            Thread.ofVirtual().start(this::readUntilTheEnd);
        }
    }

    private void readUntilTheEnd() {
        try {
            InputStream fromTheServer = connection.getInputStream();
            while (fromTheServer.read() != -1) {
                // a server that answers a slow peer at all ends the connection after that answer
            }
        } catch (IOException closed) {
            // ended without a TLS goodbye, or reset: closed as well
        }
        closedByTheServerAfter.complete(Duration.ofNanos(System.nanoTime() - connectingStartedAtNanos));
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (IOException alreadyClosed) {
            // nothing to close
        }
    }
}
