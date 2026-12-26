package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.LeanHttp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
