package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Counts the requests a server is answering, so that closing it can tell whether the application is done with
 * every one of them: the JDK server's own stop waits only a moment and lets answers that take longer go on. A
 * request counts from the moment its thread is asked for, before its head is read, until the thread is done with
 * it.
 *
 * <p>Once {@link #takeNoMore()} was called, no request begins any more. So a count of zero after it is final: the
 * application is not called again.
 */
final class RequestsUnderWay {
    private int underWay;
    private boolean takesNoMore;

    /**
     * The JDK's server goes on handing over requests of open connections while it stops; one that is refused
     * here has its connection closed by the JDK's server.
     */
    Executor countingEachRequestStartedBy(Executor startsAThreadPerRequest) {
        return request -> {
            oneBegins();
            try {
                startsAThreadPerRequest.execute(() -> {
                    try {
                        request.run();
                    } finally {
                        oneEnded();
                    }
                });
            } catch (RuntimeException | Error notStarted) {
                oneEnded();
                throw notStarted;
            }
        };
    }

    synchronized void takeNoMore() {
        takesNoMore = true;
    }

    private synchronized void oneBegins() {
        if (takesNoMore) {
            throw new RejectedExecutionException("The server closes and takes no new request.");
        }
        underWay++;
    }

    private synchronized void oneEnded() {
        underWay--;
        if (underWay == 0) {
            notifyAll();
        }
    }

    /** An interrupt ends the wait; the thread stays interrupted. */
    synchronized boolean noneLeftAfterWaitingAtMost(Duration longestWait) {
        long nanosToWait = inNanosAsFarAsTheyCount(longestWait);
        long begun = System.nanoTime();
        while (underWay > 0) {
            long nanosLeft = nanosToWait - (System.nanoTime() - begun);
            if (nanosLeft <= 0) {
                return false;
            }
            try {
                TimeUnit.NANOSECONDS.timedWait(this, nanosLeft);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** A wait longer than 292 years is one of 292 years. */
    private static long inNanosAsFarAsTheyCount(Duration wait) {
        try {
            return wait.toNanos();
        } catch (ArithmeticException moreThanALongHolds) {
            return wait.isNegative() ? 0 : Long.MAX_VALUE;
        }
    }
}
