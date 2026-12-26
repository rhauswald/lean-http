package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.LeanHttp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Closing a server that is answering requests: with a wait for them, and at once. */
class ClosingTest {
    private static final Duration LONGEST_WAIT = Duration.ofSeconds(20);

    private JdkHttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.close();
        }
    }

    private static Configuration<String> configuration() {
        return LeanHttp.forCallersOfType(String.class).reportingFailuresTo(failure -> {
        });
    }

    private void start(Configuration<String> configuration) throws IOException {
        server = JdkHttpServer.startHttp(configuration.build(),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
    }

    private Optional<String> statusOfAGetOfQuickOnANewConnection() {
        try (Socket connection = new Socket(InetAddress.getLoopbackAddress(), server.address().getPort())) {
            connection.setSoTimeout((int) LONGEST_WAIT.toMillis());
            return statusOfAGetOfQuickOn(connection);
        } catch (IOException notConnected) {
            return Optional.empty();
        }
    }

    /** The first line of the answer, its four bytes of body read past; empty when the connection ended first. */
    private static Optional<String> statusOfAGetOfQuickOn(Socket connection) {
        try {
            connection.getOutputStream().write("GET /quick HTTP/1.1\r\nHost: test\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            connection.getOutputStream().flush();
            ByteArrayOutputStream read = new ByteArrayOutputStream();
            while (!read.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\nhere")) {
                int next = connection.getInputStream().read();
                if (next == -1) {
                    return Optional.empty();
                }
                read.write(next);
            }
            return Optional.of(read.toString(StandardCharsets.US_ASCII).lines().findFirst().orElseThrow());
        } catch (SocketTimeoutException neitherAnsweredNorEnded) {
            throw new AssertionError("the connection was neither answered nor ended", neitherAnsweredNorEnded);
        } catch (IOException ended) {
            return Optional.empty();
        }
    }

    private CompletableFuture<String> bodyOfAGetOf(String path) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return Client.bodyText(Client.open(server, "GET", path));
            } catch (IOException closedAtTheStop) {
                return closedAtTheStop.toString();
            }
        }, task -> Thread.ofVirtual().start(task));
    }

    @Test
    void r11_a_waiting_close_waits_until_the_application_is_done_with_the_requests_under_way_and_interrupts_none()
            throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        CountDownLatch answerMayEnd = new CountDownLatch(1);
        CountDownLatch answeredWithoutAnInterrupt = new CountDownLatch(1);
        start(configuration().get("/slow").allowedFor(anyone()).handledBy(request -> {
            answerBegun.countDown();
            answerMayEnd.await();
            answeredWithoutAnInterrupt.countDown();
            return Answer.status(200).withText("text/plain", "late");
        }));
        bodyOfAGetOf("/slow");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

        boolean closingHadBegunBefore = server.closingHasBegun();
        boolean doneAtOnce = server.closeLettingRequestsFinish(Duration.ZERO);
        boolean closingHasBegunNow = server.closingHasBegun();
        boolean doneAfterAShortWait = server.closeLettingRequestsFinish(Duration.ofMillis(50));
        answerMayEnd.countDown();
        boolean doneAfterWaiting = server.closeLettingRequestsFinish(LONGEST_WAIT);

        assertFalse(closingHadBegunBefore);
        assertFalse(doneAtOnce);
        assertTrue(closingHasBegunNow);
        assertFalse(doneAfterAShortWait);
        assertTrue(doneAfterWaiting);
        assertEquals(0, answeredWithoutAnInterrupt.getCount());
    }

    @Test
    void r11_once_closing_has_begun_no_request_reaches_the_application_on_an_open_connection_or_a_new_one()
            throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        CountDownLatch answerMayEnd = new CountDownLatch(1);
        AtomicInteger callsOfTheApplication = new AtomicInteger();
        start(configuration()
                .get("/slow").allowedFor(anyone()).handledBy(request -> {
                    answerBegun.countDown();
                    answerMayEnd.await();
                    return Answer.status(200).withText("text/plain", "late");
                })
                .get("/quick").allowedFor(anyone()).handledBy(request -> {
                    callsOfTheApplication.incrementAndGet();
                    return Answer.status(200).withText("text/plain", "here");
                }));
        try (Socket openBefore = new Socket(InetAddress.getLoopbackAddress(), server.address().getPort())) {
            openBefore.setSoTimeout((int) LONGEST_WAIT.toMillis());
            Optional<String> beforeTheClose = statusOfAGetOfQuickOn(openBefore);
            bodyOfAGetOf("/slow");
            assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

            // The request under way keeps the JDK's server in its second, in which it still reads requests.
            boolean done = server.closeLettingRequestsFinish(Duration.ZERO);
            Optional<String> onTheOpenConnection = statusOfAGetOfQuickOn(openBefore);
            Optional<String> onANewConnection = statusOfAGetOfQuickOnANewConnection();
            answerMayEnd.countDown();
            boolean doneAfterWaiting = server.closeLettingRequestsFinish(LONGEST_WAIT);
            Optional<String> onANewConnectionOnceDone = statusOfAGetOfQuickOnANewConnection();

            assertEquals(Optional.of("HTTP/1.1 200 OK"), beforeTheClose);
            assertFalse(done);
            assertEquals(Optional.empty(), onTheOpenConnection);
            assertEquals(Optional.empty(), onANewConnection);
            assertTrue(doneAfterWaiting);
            assertEquals(Optional.empty(), onANewConnectionOnceDone);
            assertEquals(1, callsOfTheApplication.get());
        }
    }

    @Test
    void r11_a_waiting_close_waits_no_longer_than_asked() throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        CountDownLatch answerMayEnd = new CountDownLatch(1);
        start(configuration().get("/slow").allowedFor(anyone()).handledBy(request -> {
            answerBegun.countDown();
            answerMayEnd.await();
            return Answer.status(200).withText("text/plain", "late");
        }));
        bodyOfAGetOf("/slow");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

        long begun = System.nanoTime();
        boolean done = server.closeLettingRequestsFinish(Duration.ZERO);
        Duration taken = Duration.ofNanos(System.nanoTime() - begun);
        answerMayEnd.countDown();

        assertFalse(done);
        // The second the JDK's server gives the answers under way is not part of the wait.
        assertTrue(taken.compareTo(Duration.ofMillis(800)) < 0, "took " + taken);
    }

    @Test
    void r11_an_interrupt_ends_the_wait_of_a_waiting_close_and_stays_and_the_answer_under_way_still_arrives()
            throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        start(configuration().get("/slow").allowedFor(anyone()).handledBy(request -> {
            answerBegun.countDown();
            while (!server.closingHasBegun()) {
                Thread.sleep(5);
            }
            Thread.sleep(200);
            return Answer.status(200).withText("text/plain", "late, but here");
        }));
        CompletableFuture<String> body = bodyOfAGetOf("/slow");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        CompletableFuture<Boolean> stillInterrupted = new CompletableFuture<>();

        Thread.ofVirtual().start(() -> {
            Thread.currentThread().interrupt();
            done.complete(server.closeLettingRequestsFinish(LONGEST_WAIT));
            stillInterrupted.complete(Thread.currentThread().isInterrupted());
        });

        assertFalse(done.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
        assertTrue(stillInterrupted.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
        assertEquals("late, but here", body.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
    }

    @Test
    void r11_an_answer_that_goes_out_within_a_moment_of_a_waiting_close_still_arrives() throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        start(configuration().get("/slow").allowedFor(anyone()).handledBy(request -> {
            answerBegun.countDown();
            while (!server.closingHasBegun()) {
                Thread.sleep(5);
            }
            Thread.sleep(200);
            return Answer.status(200).withText("text/plain", "late, but here");
        }));
        CompletableFuture<String> body = bodyOfAGetOf("/slow");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

        boolean done = server.closeLettingRequestsFinish(LONGEST_WAIT);

        assertTrue(done);
        assertEquals("late, but here", body.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
    }

    @Test
    void r11_an_answer_that_takes_longer_than_its_second_finds_its_connection_closed() throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        CountDownLatch answerMayEnd = new CountDownLatch(1);
        start(configuration().get("/slow").allowedFor(anyone()).handledBy(request -> {
            answerBegun.countDown();
            answerMayEnd.await();
            return Answer.status(200).withText("text/plain", "too late");
        }));
        CompletableFuture<String> body = bodyOfAGetOf("/slow");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

        boolean done = server.closeLettingRequestsFinish(Duration.ZERO);
        String whatTheClientGot = body.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS);
        answerMayEnd.countDown();
        boolean doneAfterWaiting = server.closeLettingRequestsFinish(LONGEST_WAIT);

        assertFalse(done);
        assertNotEquals("too late", whatTheClientGot);
        assertTrue(doneAfterWaiting);
    }

    /**
     * A close that waits for the client cannot be interrupted. On a thread of its own it fails the test after a
     * while, and ends once the test has closed the client's side.
     */
    private static boolean onAThreadOfItsOwn(Supplier<Boolean> closing) throws Exception {
        return CompletableFuture.supplyAsync(closing, task -> Thread.ofVirtual().start(task))
                .get(LONGEST_WAIT.plusSeconds(10).toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Over HTTPS: there the JDK's server waits for a write under way before it closes its connection. The client
     * reads the first thousand bytes of the answer and then nothing more.
     */
    private Socket clientThatStopsReadingTheAnswerOf(Configuration<String> configuration, Path directory)
            throws Exception {
        ThrowawayCertificate certificate = ThrowawayCertificate.madeIn(directory);
        server = JdkHttpServer.startHttps(configuration.build(),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), certificate.forTheServer());
        Socket overTls = certificate.forAClientTrustingOnlyIt().getSocketFactory()
                .createSocket(InetAddress.getLoopbackAddress(), server.address().getPort());
        overTls.setSoTimeout((int) LONGEST_WAIT.toMillis());
        overTls.getOutputStream().write("GET /download HTTP/1.1\r\nHost: test\r\n\r\n".getBytes(
                StandardCharsets.US_ASCII));
        overTls.getOutputStream().flush();
        overTls.getInputStream().readNBytes(1000);
        return overTls;
    }

    private static Configuration<String> withAnEndlessDownload(AtomicLong written,
                                                              CompletableFuture<IOException> endOfTheBody) {
        return configuration().get("/download").allowedFor(anyone()).handledBy(request -> Answer.status(200)
                .withStream("application/octet-stream", OptionalLong.empty(), out -> {
                    try {
                        while (true) {
                            out.write(new byte[64 * 1024]);
                            written.addAndGet(64 * 1024);
                        }
                    } catch (IOException cutOff) {
                        endOfTheBody.complete(cutOff);
                        throw cutOff;
                    }
                }));
    }

    /** The writer has filled every buffer on the way to its client and waits in a write. */
    private static void awaitAWriterThatGetsNoFurther(AtomicLong written) throws InterruptedException {
        long before;
        do {
            before = written.get();
            Thread.sleep(300);
        } while (written.get() != before || before == 0);
    }

    @Test
    void r11_a_waiting_close_ends_a_streamed_answer_that_nobody_reads_once_its_second_is_over(
            @TempDir Path directory) throws Exception {
        AtomicLong written = new AtomicLong();
        CompletableFuture<IOException> endOfTheBody = new CompletableFuture<>();
        try (Socket client = clientThatStopsReadingTheAnswerOf(withAnEndlessDownload(written, endOfTheBody),
                directory)) {
            awaitAWriterThatGetsNoFurther(written);

            boolean done = onAThreadOfItsOwn(() -> server.closeLettingRequestsFinish(LONGEST_WAIT));

            assertTrue(done);
            assertTrue(endOfTheBody.isDone());
        }
    }

    @Test
    void r11_a_waiting_close_ends_an_answer_held_in_memory_that_nobody_reads_once_its_second_is_over(
            @TempDir Path directory) throws Exception {
        String fiftyMegabytes = "x".repeat(50 * 1024 * 1024);
        try (Socket client = clientThatStopsReadingTheAnswerOf(configuration().get("/download")
                .allowedFor(anyone()).handledBy(request -> Answer.status(200)
                        .withText("text/plain", fiftyMegabytes)), directory)) {

            boolean done = onAThreadOfItsOwn(() -> server.closeLettingRequestsFinish(LONGEST_WAIT));

            assertTrue(done);
        }
    }

    @Test
    void r11_close_ends_at_once_a_streamed_answer_whose_write_waits_for_its_client(@TempDir Path directory)
            throws Exception {
        AtomicLong written = new AtomicLong();
        CompletableFuture<IOException> endOfTheBody = new CompletableFuture<>();
        try (Socket client = clientThatStopsReadingTheAnswerOf(withAnEndlessDownload(written, endOfTheBody),
                directory)) {
            awaitAWriterThatGetsNoFurther(written);

            onAThreadOfItsOwn(() -> {
                server.close();
                return true;
            });

            assertInstanceOf(IOException.class, endOfTheBody.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
        }
    }

    @Test
    void r11_a_streamed_answer_that_ends_within_its_second_of_a_waiting_close_arrives_whole() throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        start(configuration().get("/stream").allowedFor(anyone()).handledBy(request -> Answer.status(200)
                .withStream("text/plain", OptionalLong.empty(), out -> {
                    out.write("first".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    answerBegun.countDown();
                    try {
                        while (!server.closingHasBegun()) {
                            Thread.sleep(5);
                        }
                        Thread.sleep(200);
                    } catch (InterruptedException interrupted) {
                        throw new IOException(interrupted);
                    }
                    out.write(", last".getBytes(StandardCharsets.US_ASCII));
                })));
        CompletableFuture<String> body = bodyOfAGetOf("/stream");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

        boolean done = server.closeLettingRequestsFinish(LONGEST_WAIT);

        assertTrue(done);
        assertEquals("first, last", body.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
    }

    @Test
    void r11_close_ends_at_once_what_a_waiting_close_left_under_way() throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        CompletableFuture<InterruptedException> brokenOff = new CompletableFuture<>();
        start(configuration().get("/endless").allowedFor(anyone()).handledBy(request -> {
            answerBegun.countDown();
            try {
                new CountDownLatch(1).await();
                return Answer.status(200);
            } catch (InterruptedException interrupted) {
                brokenOff.complete(interrupted);
                throw interrupted;
            }
        }));
        bodyOfAGetOf("/endless");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

        boolean doneBeforeClose = server.closeLettingRequestsFinish(Duration.ZERO);
        server.close();
        boolean doneAfterClose = server.closeLettingRequestsFinish(LONGEST_WAIT);

        assertFalse(doneBeforeClose);
        assertTrue(doneAfterClose);
        assertTrue(brokenOff.isDone());
    }
}
