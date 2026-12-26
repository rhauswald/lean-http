package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.StreamedBody;
import io.github.rhauswald.leanhttp.server.RequestProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A server that gets a new certificate while it runs. Each connection is a socket of its own here, so that the
 * test knows which connection an answer came on.
 */
class CertificateChangedWhileTheServerRunsTest {
    private static final Duration LONGEST_WAIT = Duration.ofSeconds(20);
    private static final byte[] DOWNLOAD = bytesNumbered(4 * 1024 * 1024);
    private static final int BYTES_PER_PIECE_OF_THE_DOWNLOAD = 16 * 1024;
    private static final InetSocketAddress ANY_FREE_LOOPBACK_PORT =
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);

    private static ThrowawayCertificate first;
    private static ThrowawayCertificate second;

    private JdkHttpServer server;
    private volatile CountDownLatch answerHeld = new CountDownLatch(0);
    private volatile CountDownLatch heldAnswerMayGo = new CountDownLatch(0);

    @BeforeAll
    static void makeTheCertificates(@TempDir Path directory) throws Exception {
        first = ThrowawayCertificate.madeIn(directory, "first");
        second = ThrowawayCertificate.madeIn(directory, "second");
    }

    @BeforeEach
    void start() throws Exception {
        server = JdkHttpServer.startHttps(application(), ANY_FREE_LOOPBACK_PORT, first.withItsKey());
    }

    @AfterEach
    void close() {
        server.close();
    }

    private static byte[] bytesNumbered(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (i * 31 + i / 251);
        }
        return bytes;
    }

    /** GET /state answers a few bytes, GET /held answers once the test lets it, GET /download streams DOWNLOAD. */
    private RequestProcessor application() {
        return LeanHttp.forCallersOfType(String.class)
                .reportingFailuresTo(failure -> {
                })
                .get("/state").allowedFor(anyone()).handledBy(request -> Answer.status(200)
                        .withText("text/plain", "here"))
                .get("/held").allowedFor(anyone()).handledBy(request -> {
                    answerHeld.countDown();
                    if (!heldAnswerMayGo.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS)) {
                        throw new IllegalStateException("the test did not let the answer go");
                    }
                    return Answer.status(200).withText("text/plain", "held");
                })
                .get("/download").allowedFor(anyone()).handledBy(request -> Answer.status(200).withStream(
                        StreamedBody.ofUnknownLength("application/octet-stream", out -> {
                            for (int start = 0; start < DOWNLOAD.length; start += BYTES_PER_PIECE_OF_THE_DOWNLOAD) {
                                out.write(DOWNLOAD, start, BYTES_PER_PIECE_OF_THE_DOWNLOAD);
                            }
                        })))
                .build();
    }

    private Connection connectionTrustingOnly(ThrowawayCertificate certificate) throws Exception {
        return Connection.madeWith(certificate.forAClientTrustingOnlyIt(), server.address().getPort());
    }

    @Test
    void r11_a_connection_made_after_the_change_shows_the_new_certificate_and_cannot_resume_a_session_of_the_old_one()
            throws Exception {
        SSLContext trustingTheFirst = first.forAClientTrustingOnlyIt();
        X509Certificate shownBefore;
        long firstSessionBegan;
        long sessionOfTheNextConnectionBegan;
        try (Connection before = Connection.madeWith(trustingTheFirst, server.address().getPort())) {
            shownBefore = before.certificateShown();
            firstSessionBegan = before.sessionBegan();
            before.get("/state");
        }
        // Long enough that a session of its own would have begun at another time.
        Thread.sleep(50);
        try (Connection before = Connection.madeWith(trustingTheFirst, server.address().getPort())) {
            sessionOfTheNextConnectionBegan = before.sessionBegan();
            before.get("/state");
        }

        server.changeCertificateForNewConnections(second.withItsKey());

        assertEquals(first.certificate(), shownBefore);
        assertEquals(firstSessionBegan, sessionOfTheNextConnectionBegan,
                "before the change a connection resumes the session of the one before it");
        assertThrows(SSLHandshakeException.class,
                () -> Connection.madeWith(trustingTheFirst, server.address().getPort()),
                "a client that trusts only the old certificate, and holds a session of it, no longer connects");
        try (Connection after = connectionTrustingOnly(second)) {
            assertEquals(second.certificate(), after.certificateShown());
            HeadOfAnAnswer answer = after.get("/state");
            assertEquals(200, answer.status());
            assertFalse(answer.closesTheConnection());
            assertEquals(200, after.get("/state").status(), "a connection of the new certificate stays open");
        }
    }

    @Test
    void r11_a_connection_made_before_the_change_carries_its_next_answer_and_is_then_closed() throws Exception {
        try (Connection before = connectionTrustingOnly(first)) {
            HeadOfAnAnswer beforeTheChange = before.get("/state");

            server.changeCertificateForNewConnections(second.withItsKey());
            HeadOfAnAnswer next = before.get("/state");

            assertFalse(beforeTheChange.closesTheConnection());
            assertEquals(200, next.status());
            assertTrue(next.closesTheConnection());
            before.awaitTheEndOfTheConnection();
        }
    }

    @Test
    void r11_a_request_under_way_at_the_change_is_answered_on_its_connection_which_is_then_closed()
            throws Exception {
        try (Connection before = connectionTrustingOnly(first)) {
            heldAnswerMayGo = new CountDownLatch(1);
            answerHeld = new CountDownLatch(1);
            before.send("/held");
            assertTrue(answerHeld.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

            server.changeCertificateForNewConnections(second.withItsKey());
            heldAnswerMayGo.countDown();
            HeadOfAnAnswer head = before.head();

            assertEquals(200, head.status());
            assertTrue(head.closesTheConnection());
            assertEquals("held", new String(before.body(head), StandardCharsets.UTF_8));
            before.awaitTheEndOfTheConnection();
        }
    }

    @Test
    void r11_a_download_under_way_at_the_change_ends_whole_over_the_old_certificate() throws Exception {
        try (Connection before = connectionTrustingOnly(first)) {
            CertificateAndKey secondWithItsKey = second.withItsKey();
            before.send("/download");
            HeadOfAnAnswer head = before.head();

            byte[] whole = before.chunkedBodyDoingAfterItsFirstChunk(
                    () -> server.changeCertificateForNewConnections(secondWithItsKey));

            assertEquals("chunked", head.lines().get("transfer-encoding"));
            assertArrayEquals(DOWNLOAD, whole);
            assertEquals(first.certificate(), before.certificateShown());
            assertTrue(before.get("/state").closesTheConnection(),
                    "the head of the download went out before the change; the next answer ends the connection");
            before.awaitTheEndOfTheConnection();
        }
    }

    @Test
    void r11_a_certificate_that_cannot_be_served_is_refused_and_the_old_one_stays() throws Exception {
        PrivateKey notEncodedAsAKeyStoreKeepsIt = new PrivateKey() {
            @Override
            public String getAlgorithm() {
                return "EC";
            }

            @Override
            public String getFormat() {
                return "made up";
            }

            @Override
            public byte[] getEncoded() {
                return null;
            }
        };

        assertThrows(IllegalArgumentException.class, () -> server.changeCertificateForNewConnections(
                CertificateAndKey.of(second.certificate(), notEncodedAsAKeyStoreKeepsIt)));

        try (Connection after = connectionTrustingOnly(first)) {
            assertEquals(first.certificate(), after.certificateShown());
            assertEquals(200, after.get("/state").status());
        }
    }

    @Test
    void r11_a_key_that_does_not_belong_to_its_certificate_is_refused_at_the_change_and_at_the_start()
            throws Exception {
        CertificateAndKey secondWithTheKeyOfTheFirst = CertificateAndKey.of(second.certificate(), first.key());

        assertThrows(IllegalArgumentException.class,
                () -> server.changeCertificateForNewConnections(secondWithTheKeyOfTheFirst));
        assertThrows(IllegalArgumentException.class, () -> JdkHttpServer.startHttps(application(),
                ANY_FREE_LOOPBACK_PORT, secondWithTheKeyOfTheFirst));

        try (Connection after = connectionTrustingOnly(first)) {
            assertEquals(first.certificate(), after.certificateShown());
            assertEquals(200, after.get("/state").status());
        }
    }

    @Test
    void r11_a_chain_of_two_is_shown_whole_with_the_servers_own_certificate_first() throws Exception {
        CertificateAndKey chainOfTwo = second.withItsKeyAndACertificateIssuedBy(first);

        server.changeCertificateForNewConnections(chainOfTwo);

        try (Connection after = Connection.madeWith(
                ThrowawayCertificate.forAClientTrustingOnly(chainOfTwo.serverCertificate()),
                server.address().getPort())) {
            assertEquals(List.<Certificate>copyOf(chainOfTwo.chain()), after.chainShown());
            assertEquals(200, after.get("/state").status());
        }
    }

    @Test
    void r11_the_same_certificate_with_another_chain_is_a_change_too() throws Exception {
        CertificateAndKey chainOfTwo = second.withItsKeyAndACertificateIssuedBy(first);
        CertificateAndKey withoutItsIssuer = CertificateAndKey.of(chainOfTwo.serverCertificate(), second.key());
        SSLContext trustingIt = ThrowawayCertificate.forAClientTrustingOnly(chainOfTwo.serverCertificate());
        server.changeCertificateForNewConnections(withoutItsIssuer);
        try (Connection before = Connection.madeWith(trustingIt, server.address().getPort())) {
            HeadOfAnAnswer beforeTheChange = before.get("/state");

            server.changeCertificateForNewConnections(chainOfTwo);
            HeadOfAnAnswer next = before.get("/state");

            assertFalse(beforeTheChange.closesTheConnection());
            assertTrue(next.closesTheConnection());
            before.awaitTheEndOfTheConnection();
        }
    }

    @Test
    void r11_only_a_server_started_with_a_certificate_can_change_it() throws Exception {
        try (JdkHttpServer overPlainHttp = JdkHttpServer.startHttp(application(), ANY_FREE_LOOPBACK_PORT);
             JdkHttpServer withATlsContextOfItsOwn = JdkHttpServer.startHttps(application(),
                     ANY_FREE_LOOPBACK_PORT, first.forTheServer())) {
            assertThrows(IllegalStateException.class,
                    () -> overPlainHttp.changeCertificateForNewConnections(second.withItsKey()));
            assertThrows(IllegalStateException.class,
                    () -> withATlsContextOfItsOwn.changeCertificateForNewConnections(second.withItsKey()));
        }
    }

    @Test
    void r11_a_chain_starts_with_the_servers_own_certificate() throws Exception {
        CertificateAndKey withItsKey = first.withItsKey();

        assertEquals(first.certificate(), withItsKey.serverCertificate());
        assertFalse(withItsKey.toString().contains(withItsKey.privateKey().toString()));
        assertThrows(IllegalArgumentException.class,
                () -> new CertificateAndKey(List.of(), withItsKey.privateKey()));
    }

    /** The first line's status and the header lines, names in lower case. */
    private record HeadOfAnAnswer(int status, Map<String, String> lines) {
        boolean closesTheConnection() {
            return "close".equalsIgnoreCase(lines.get("connection"));
        }
    }

    private static final class Connection implements AutoCloseable {
        private final SSLSocket socket;
        private final InputStream in;
        private final OutputStream out;

        private Connection(SSLSocket socket) throws IOException {
            this.socket = socket;
            this.in = socket.getInputStream();
            this.out = socket.getOutputStream();
        }

        static Connection madeWith(SSLContext trusting, int port) throws IOException {
            SSLSocket socket = (SSLSocket) trusting.getSocketFactory().createSocket("127.0.0.1", port);
            try {
                SSLParameters checkingTheName = socket.getSSLParameters();
                checkingTheName.setEndpointIdentificationAlgorithm("HTTPS");
                socket.setSSLParameters(checkingTheName);
                socket.setSoTimeout((int) LONGEST_WAIT.toMillis());
                socket.startHandshake();
                return new Connection(socket);
            } catch (IOException | RuntimeException notConnected) {
                socket.close();
                throw notConnected;
            }
        }

        X509Certificate certificateShown() throws IOException {
            return (X509Certificate) socket.getSession().getPeerCertificates()[0];
        }

        List<Certificate> chainShown() throws IOException {
            return List.of(socket.getSession().getPeerCertificates());
        }

        /** A connection that resumes a session has the time at which that session began. */
        long sessionBegan() {
            return socket.getSession().getCreationTime();
        }

        void send(String path) throws IOException {
            out.write(("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        HeadOfAnAnswer get(String path) throws IOException {
            send(path);
            HeadOfAnAnswer head = head();
            body(head);
            return head;
        }

        byte[] body(HeadOfAnAnswer head) throws IOException {
            return in.readNBytes(Integer.parseInt(head.lines().getOrDefault("content-length", "0")));
        }

        HeadOfAnAnswer head() throws IOException {
            Map<String, String> lines = new HashMap<>();
            int status = Integer.parseInt(line().split(" ")[1]);
            for (String line = line(); !line.isEmpty(); line = line()) {
                int colon = line.indexOf(':');
                lines.put(line.substring(0, colon).strip().toLowerCase(Locale.ROOT),
                        line.substring(colon + 1).strip());
            }
            return new HeadOfAnAnswer(status, lines);
        }

        byte[] chunkedBodyDoingAfterItsFirstChunk(Runnable whatToDo) throws IOException {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            boolean first = true;
            for (int length = chunkLength(); length > 0; length = chunkLength()) {
                body.write(in.readNBytes(length));
                line();
                if (first) {
                    whatToDo.run();
                    first = false;
                }
            }
            line();
            return body.toByteArray();
        }

        private int chunkLength() throws IOException {
            return Integer.parseInt(line().split(";")[0].strip(), 16);
        }

        /** The server closes the connection: the next read finds its end, or the other side gone. */
        void awaitTheEndOfTheConnection() {
            try {
                assertEquals(-1, in.read());
            } catch (SocketTimeoutException notClosed) {
                throw new AssertionError("the connection was not closed within " + LONGEST_WAIT.toSeconds() + " s");
            } catch (IOException closedWithoutAGoodbye) {
                // closed all the same
            }
        }

        private String line() throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            for (int read = in.read(); read != '\n'; read = in.read()) {
                if (read == -1) {
                    throw new IOException("the connection ended in the middle of a line");
                }
                if (read != '\r') {
                    line.write(read);
                }
            }
            return line.toString(StandardCharsets.US_ASCII);
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
