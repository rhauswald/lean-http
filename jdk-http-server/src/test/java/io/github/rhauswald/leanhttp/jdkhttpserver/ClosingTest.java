package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.LeanHttp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    void r11_a_waiting_close_takes_no_new_requests_and_waits_until_the_application_is_done_with_those_under_way()
            throws Exception {
        CountDownLatch answerBegun = new CountDownLatch(1);
        CountDownLatch answerMayEnd = new CountDownLatch(1);
        CountDownLatch applicationIsDone = new CountDownLatch(1);
        start(configuration().get("/slow").allowedFor(anyone()).handledBy(request -> {
            answerBegun.countDown();
            try {
                answerMayEnd.await();
                return Answer.status(200).withText("text/plain", "late");
            } finally {
                applicationIsDone.countDown();
            }
        }));
        bodyOfAGetOf("/slow");
        assertTrue(answerBegun.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));

        boolean closingHadBegunBefore = server.closingHasBegun();
        boolean doneAtOnce = server.closeLettingRequestsFinish(Duration.ZERO);
        boolean closingHasBegunNow = server.closingHasBegun();
        assertThrows(IOException.class,
                () -> new Socket(InetAddress.getLoopbackAddress(), server.address().getPort()).close());
        answerMayEnd.countDown();
        boolean doneAfterWaiting = server.closeLettingRequestsFinish(LONGEST_WAIT);

        assertFalse(closingHadBegunBefore);
        assertFalse(doneAtOnce);
        assertTrue(closingHasBegunNow);
        assertTrue(doneAfterWaiting);
        assertEquals(0, applicationIsDone.getCount());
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

    /**
     * A close that waits for the client cannot be interrupted. On a thread of its own it fails the test after a
     * while, and ends once the test has closed the client's side.
     */
    private static boolean onAThreadOfItsOwn(Supplier<Boolean> closing) throws Exception {
        return CompletableFuture.supplyAsync(closing, task -> Thread.ofVirtual().start(task))
                .get(LONGEST_WAIT.plusSeconds(10).toSeconds(), TimeUnit.SECONDS);
    }

    /** Over HTTPS: there the JDK's server waits for a write under way before it closes its connection. */
    private CompletableFuture<IOException> endOfAnEndlessDownloadNobodyReads(Path directory, Socket[] connection)
            throws Exception {
        ThrowawayCertificate certificate = ThrowawayCertificate.madeIn(directory);
        CompletableFuture<IOException> endOfTheBody = new CompletableFuture<>();
        server = JdkHttpServer.startHttps(configuration().get("/endless").allowedFor(anyone())
                        .handledBy(request -> Answer.status(200)
                                .withStream("application/octet-stream", OptionalLong.empty(), out -> {
                                    try {
                                        while (true) {
                                            out.write(new byte[64 * 1024]);
                                        }
                                    } catch (IOException cutOff) {
                                        endOfTheBody.complete(cutOff);
                                        throw cutOff;
                                    }
                                })).build(),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), certificate.forTheServer());
        SSLSocket overTls = (SSLSocket) certificate.forAClientTrustingOnlyIt().getSocketFactory()
                .createSocket(InetAddress.getLoopbackAddress(), server.address().getPort());
        connection[0] = overTls;
        overTls.startHandshake();
        overTls.getOutputStream().write("GET /endless HTTP/1.1\r\nHost: test\r\n\r\n".getBytes(
                StandardCharsets.US_ASCII));
        overTls.getOutputStream().flush();
        overTls.getInputStream().readNBytes(1000);
        return endOfTheBody;
    }

    @Test
    void r11_a_waiting_close_cuts_off_a_streamed_answer_that_nobody_reads_and_does_not_wait_for_the_client(
            @TempDir Path directory) throws Exception {
        Socket[] connection = new Socket[1];
        try {
            CompletableFuture<IOException> endOfTheBody = endOfAnEndlessDownloadNobodyReads(directory, connection);

            boolean done = onAThreadOfItsOwn(() -> server.closeLettingRequestsFinish(LONGEST_WAIT));

            assertTrue(done);
            assertTrue(endOfTheBody.isDone());
        } finally {
            connection[0].close();
        }
    }

    @Test
    void r11_close_cuts_off_a_streamed_answer_that_nobody_reads_and_does_not_wait_for_the_client(
            @TempDir Path directory) throws Exception {
        Socket[] connection = new Socket[1];
        try {
            CompletableFuture<IOException> endOfTheBody = endOfAnEndlessDownloadNobodyReads(directory, connection);

            onAThreadOfItsOwn(() -> {
                server.close();
                return true;
            });

            assertInstanceOf(IOException.class, endOfTheBody.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS));
        } finally {
            connection[0].close();
        }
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
