package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.StreamedBody;
import io.github.rhauswald.leanhttp.server.RequestProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Connections that are slow on purpose: they must not keep others out, and a request that is only slow after its
 * head, in its body or in reading its answer, must not be cut off.
 */
class SlowRequestHeadsTest {
    /** Long enough that no request of the tests themselves comes near it on a slow and busy machine. */
    private static final Duration TIME_FOR_A_HEAD = Duration.ofSeconds(3);
    private static final Duration A_SLOW_MACHINE_MAY_TAKE_IN_ADDITION = Duration.ofSeconds(60);
    private static final int PIECES_OF_A_BODY_SENT_SLOWLY = 8;
    private static final byte[] BEGINNING_OF_A_TLS_HANDSHAKE_THAT_GOES_ON_FOR_512_BYTES =
            {0x16, 0x03, 0x01, 0x02, 0x00, 0x01};
    /** More than the buffers on the way to a client hold, so that its writer waits for a client that reads slowly. */
    private static final byte[] DOWNLOAD = bytesNumbered(32 * 1024 * 1024);
    private static final int REQUESTS_SENT_AT_THE_SAME_MOMENT = 200;
    private static final int BYTES_PER_PIECE_OF_THE_DOWNLOAD = 16 * 1024;
    private static final InetSocketAddress ANY_FREE_LOOPBACK_PORT =
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);

    private static ThrowawayCertificate certificate;
    private static SSLContext trustingTheServer;

    private JdkHttpServer server;
    private final List<SlowPeer> slowPeers = new ArrayList<>();
    private volatile byte[] lastUpload = new byte[0];
    private String scheme = "https";

    @BeforeAll
    static void makeTheCertificate(@TempDir Path directory) throws Exception {
        certificate = ThrowawayCertificate.madeIn(directory);
        trustingTheServer = certificate.forAClientTrustingOnlyIt();
    }

    @AfterEach
    void close() {
        slowPeers.forEach(SlowPeer::close);
        if (server != null) {
            server.close();
        }
    }

    private static byte[] bytesNumbered(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (i * 31 + i / 251);
        }
        return bytes;
    }

    /** GET /state answers a few bytes, POST /upload keeps the whole body, GET /download streams DOWNLOAD. */
    private RequestProcessor application() {
        return LeanHttp.forCallersOfType(String.class)
                .reportingFailuresTo(failure -> {
                })
                .get("/state").allowedFor(anyone()).handledBy(request -> Answer.status(200)
                        .withText("text/plain", "here"))
                .post("/upload").allowedFor(anyone()).handledBy(request -> {
                    lastUpload = request.body().readAllBytes();
                    return Answer.status(200).withText("text/plain", "received " + lastUpload.length + " bytes");
                })
                .get("/download").allowedFor(anyone()).handledBy(request -> Answer.status(200).withStream(
                        StreamedBody.ofUnknownLength("application/octet-stream", out -> {
                            for (int start = 0; start < DOWNLOAD.length; start += BYTES_PER_PIECE_OF_THE_DOWNLOAD) {
                                out.write(DOWNLOAD, start,
                                        Math.min(BYTES_PER_PIECE_OF_THE_DOWNLOAD, DOWNLOAD.length - start));
                            }
                        })))
                .build();
    }

    private void startHttps(RequestHeadLimits limits) throws Exception {
        server = JdkHttpServer.startHttps(application(), ANY_FREE_LOOPBACK_PORT, certificate.forTheServer(), limits);
    }

    private HttpURLConnection connectionForAGetOf(String path) throws IOException {
        HttpURLConnection connection = Client.open(scheme, server, "GET", path);
        if (connection instanceof HttpsURLConnection overTls) {
            overTls.setSSLSocketFactory(trustingTheServer.getSocketFactory());
        }
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(60_000);
        return connection;
    }

    private int statusOfAGetOf(String path) throws IOException {
        HttpURLConnection connection = connectionForAGetOf(path);
        try (InputStream body = connection.getInputStream()) {
            body.readAllBytes();
        }
        return connection.getResponseCode();
    }

    private void assertClosedOnceTheTimeForAHeadWasUp(SlowPeer slow) throws InterruptedException {
        Duration closedAfter = slow.awaitClosedByTheServerWithin(
                TIME_FOR_A_HEAD.plus(A_SLOW_MACHINE_MAY_TAKE_IN_ADDITION));
        assertTrue(closedAfter.compareTo(TIME_FOR_A_HEAD) >= 0, closedAfter.toString());
    }

    @Test
    void r11_connections_that_stop_in_the_middle_of_the_tls_handshake_are_closed_once_their_time_is_up()
            throws Exception {
        startHttps(new RequestHeadLimits(TIME_FOR_A_HEAD, 50));
        for (int i = 0; i < 20; i++) {
            SlowPeer stopped = SlowPeer.connectedTo(server);
            stopped.send(BEGINNING_OF_A_TLS_HANDSHAKE_THAT_GOES_ON_FOR_512_BYTES);
            slowPeers.add(stopped);
        }

        int statusMeanwhile = statusOfAGetOf("/state");
        for (SlowPeer stopped : slowPeers) {
            assertClosedOnceTheTimeForAHeadWasUp(stopped);
        }

        assertEquals(200, statusMeanwhile);
        assertEquals(200, statusOfAGetOf("/state"));
    }

    @Test
    void r11_connections_that_send_a_head_byte_by_byte_without_ever_ending_it_are_closed_once_their_time_is_up()
            throws Exception {
        startHttps(new RequestHeadLimits(TIME_FOR_A_HEAD, 50));
        for (int i = 0; i < 5; i++) {
            SlowPeer trickling = SlowPeer.connectedOverTlsTo(server, trustingTheServer);
            trickling.sendByteByByteUntilClosed("GET /state HTTP/1.1\r\nHost: test\r\nX-Slow: " + "a".repeat(10_000));
            slowPeers.add(trickling);
        }

        int statusMeanwhile = statusOfAGetOf("/state");
        for (SlowPeer trickling : slowPeers) {
            assertClosedOnceTheTimeForAHeadWasUp(trickling);
        }

        assertEquals(200, statusMeanwhile);
        assertEquals(200, statusOfAGetOf("/state"));
    }

    @Test
    void r11_over_plain_http_too_a_head_sent_byte_by_byte_without_ever_ending_is_cut_off() throws Exception {
        scheme = "http";
        server = JdkHttpServer.startHttp(application(), ANY_FREE_LOOPBACK_PORT,
                new RequestHeadLimits(TIME_FOR_A_HEAD, 50));
        SlowPeer trickling = SlowPeer.connectedTo(server);
        trickling.sendByteByByteUntilClosed("GET /state HTTP/1.1\r\nHost: test\r\nX-Slow: " + "a".repeat(10_000));
        slowPeers.add(trickling);

        int statusMeanwhile = statusOfAGetOf("/state");
        assertClosedOnceTheTimeForAHeadWasUp(trickling);

        assertEquals(200, statusMeanwhile);
    }

    @Test
    void r11_when_all_places_for_unfinished_heads_are_taken_the_oldest_goes_and_the_newest_gets_in()
            throws Exception {
        startHttps(new RequestHeadLimits(Duration.ofMinutes(10), 4));
        for (int i = 0; i < 5; i++) {
            SlowPeer halfAHead = SlowPeer.connectedOverTlsTo(server, trustingTheServer);
            halfAHead.send("GET /state HTTP/1.1\r\nHo");
            slowPeers.add(halfAHead);
        }

        slowPeers.getFirst().awaitClosedByTheServerWithin(A_SLOW_MACHINE_MAY_TAKE_IN_ADDITION);
        int statusOfARequestThatTakesAPlaceForAMoment = statusOfAGetOf("/state");
        slowPeers.get(1).awaitClosedByTheServerWithin(A_SLOW_MACHINE_MAY_TAKE_IN_ADDITION);

        assertEquals(200, statusOfARequestThatTakesAPlaceForAMoment);
        for (SlowPeer kept : slowPeers.subList(2, 5)) {
            kept.send("st: test\r\n\r\n");
            assertEquals("HTTP/1.1 200 OK", kept.statusLineOfTheAnswer());
        }
    }

    @Test
    void r11_a_body_that_arrives_more_slowly_than_the_time_for_a_head_is_read_to_its_end() throws Exception {
        startHttps(new RequestHeadLimits(TIME_FOR_A_HEAD, 50));
        byte[] body = bytesNumbered(200_000);
        Duration pauseBetweenPieces = TIME_FOR_A_HEAD.multipliedBy(2).dividedBy(PIECES_OF_A_BODY_SENT_SLOWLY);
        SlowPeer uploading = SlowPeer.connectedOverTlsTo(server, trustingTheServer);
        slowPeers.add(uploading);

        uploading.send("POST /upload HTTP/1.1\r\nHost: test\r\nContent-Length: " + body.length + "\r\n\r\n");
        int pieceLength = body.length / PIECES_OF_A_BODY_SENT_SLOWLY + 1;
        for (int start = 0; start < body.length; start += pieceLength) {
            Thread.sleep(pauseBetweenPieces);
            uploading.send(Arrays.copyOfRange(body, start, Math.min(body.length, start + pieceLength)));
        }

        assertEquals("HTTP/1.1 200 OK", uploading.statusLineOfTheAnswer());
        assertArrayEquals(body, lastUpload);
    }

    @Test
    void r11_a_streamed_answer_read_more_slowly_than_the_time_for_a_head_arrives_whole() throws Exception {
        startHttps(new RequestHeadLimits(TIME_FOR_A_HEAD, 50));

        byte[] downloaded;
        try (InputStream readSlowly = new SlowlyReadStream(connectionForAGetOf("/download").getInputStream(),
                TIME_FOR_A_HEAD.multipliedBy(2))) {
            downloaded = readSlowly.readAllBytes();
        }

        assertArrayEquals(DOWNLOAD, downloaded);
    }

    @Test
    void r11_a_server_started_without_limits_answers_two_hundred_requests_whose_heads_arrive_at_the_same_moment()
            throws Exception {
        server = JdkHttpServer.startHttps(application(), ANY_FREE_LOOPBACK_PORT, certificate.forTheServer());
        for (int i = 0; i < REQUESTS_SENT_AT_THE_SAME_MOMENT; i++) {
            SlowPeer halfAHead = SlowPeer.connectedOverTlsTo(server, trustingTheServer);
            halfAHead.send("GET /state HTTP/1.1\r\nHo");
            slowPeers.add(halfAHead);
        }

        for (SlowPeer withTheRestOfItsHead : slowPeers) {
            withTheRestOfItsHead.send("st: test\r\n\r\n");
        }

        for (SlowPeer answered : slowPeers) {
            assertEquals("HTTP/1.1 200 OK", answered.statusLineOfTheAnswer());
        }
    }

    @Test
    void r11_a_server_started_without_limits_has_the_default_ones_and_no_server_starts_without_any()
            throws Exception {
        try (JdkHttpServer overHttp = JdkHttpServer.startHttp(application(), ANY_FREE_LOOPBACK_PORT);
             JdkHttpServer overHttps = JdkHttpServer.startHttps(application(), ANY_FREE_LOOPBACK_PORT,
                     certificate.forTheServer())) {
            assertEquals(RequestHeadLimits.DEFAULT, overHttp.limitsOnRequestHeads());
            assertEquals(RequestHeadLimits.DEFAULT, overHttps.limitsOnRequestHeads());
        }
        assertThrows(NullPointerException.class,
                () -> JdkHttpServer.startHttp(application(), ANY_FREE_LOOPBACK_PORT, null));
        assertThrows(NullPointerException.class,
                () -> JdkHttpServer.startHttps(application(), ANY_FREE_LOOPBACK_PORT, certificate.forTheServer(),
                        null));
    }

    @Test
    void r11_a_time_for_a_head_too_long_to_count_limits_nothing() throws Exception {
        startHttps(new RequestHeadLimits(Duration.ofSeconds(Long.MAX_VALUE), 50));

        assertEquals(200, statusOfAGetOf("/state"));
    }

    @Test
    void r11_limits_must_allow_some_time_and_at_least_one_head() {
        assertEquals(Duration.ofSeconds(30), RequestHeadLimits.DEFAULT.longestTimeForAHead());
        assertEquals(1000, RequestHeadLimits.DEFAULT.mostUnfinishedHeadsAtOnce());
        assertThrows(IllegalArgumentException.class,
                () -> new RequestHeadLimits(Duration.ZERO, 50));
        assertThrows(IllegalArgumentException.class,
                () -> new RequestHeadLimits(Duration.ofSeconds(1), 0));
    }

    /** Reads a few bytes at a time with a pause, for a while; then as fast as it can. */
    private static final class SlowlyReadStream extends InputStream {
        private static final int BYTES_PER_READ = 16;
        private final InputStream read;
        private final long readSlowlyUntilNanos;

        private SlowlyReadStream(InputStream read, Duration slowlyFor) {
            this.read = read;
            this.readSlowlyUntilNanos = System.nanoTime() + slowlyFor.toNanos();
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] into, int offset, int length) throws IOException {
            if (System.nanoTime() < readSlowlyUntilNanos) {
                try {
                    Thread.sleep(Duration.ofMillis(100));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException(interrupted);
                }
                return read.read(into, offset, Math.min(length, BYTES_PER_READ));
            }
            return read.read(into, offset, length);
        }

        @Override
        public void close() throws IOException {
            read.close();
        }
    }
}
