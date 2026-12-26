package io.github.rhauswald.leanhttp.jdkhttpserver;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The JDK's server hands over one task per request as soon as its first byte has arrived; the task reads the head
 * and then calls the application. So a request must count from that hand-over, not only once its thread runs.
 */
class RequestsUnderWayTest {

    @Test
    void r11_a_request_counts_from_the_moment_its_thread_is_asked_for_until_the_thread_is_done() throws Exception {
        RequestsUnderWay requests = new RequestsUnderWay();
        CountDownLatch theThreadMayStart = new CountDownLatch(1);
        requests.countingEachRequestStartedBy(request -> Thread.ofVirtual().start(() -> {
            try {
                theThreadMayStart.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            request.run();
        })).execute(() -> {
        });

        boolean noneLeftBeforeTheThreadRuns = requests.noneLeftAfterWaitingAtMost(Duration.ZERO);
        theThreadMayStart.countDown();
        boolean noneLeftOnceTheThreadIsDone = requests.noneLeftAfterWaitingAtMost(Duration.ofMinutes(1));

        assertFalse(noneLeftBeforeTheThreadRuns);
        assertTrue(noneLeftOnceTheThreadIsDone);
    }

    @Test
    void r11_a_request_whose_thread_could_not_be_started_does_not_count() {
        RequestsUnderWay requests = new RequestsUnderWay();

        assertThrows(RejectedExecutionException.class, () -> requests.countingEachRequestStartedBy(request -> {
            throw new RejectedExecutionException("no more threads");
        }).execute(() -> {
        }));

        assertTrue(requests.noneLeftAfterWaitingAtMost(Duration.ZERO));
    }
}
