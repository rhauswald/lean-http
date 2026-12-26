package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.LeanHttp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
