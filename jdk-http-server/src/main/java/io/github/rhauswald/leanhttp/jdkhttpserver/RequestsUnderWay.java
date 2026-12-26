package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executor;

/**
 * Counts the requests a server is answering, so that closing it can tell whether the application is done with
 * every one of them: the JDK server's own stop waits only a moment and lets answers that take longer go on. A
 * request counts from the moment its thread is asked for, before its head is read, until the thread is done with
 * it.
 */
final class RequestsUnderWay {
    private int underWay;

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

    private synchronized void oneBegins() {
        underWay++;
    }

    private synchronized void oneEnded() {
        underWay--;
        if (underWay == 0) {
            notifyAll();
        }
    }

    synchronized boolean noneLeftAfterWaitingAtMost(Duration longestWait) {
        Instant waitUntil = Instant.now().plus(longestWait);
        while (underWay > 0) {
            Duration left = Duration.between(Instant.now(), waitUntil);
            if (!left.isPositive()) {
                return false;
            }
            try {
                wait(Math.max(1, left.toMillis()));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }
}
