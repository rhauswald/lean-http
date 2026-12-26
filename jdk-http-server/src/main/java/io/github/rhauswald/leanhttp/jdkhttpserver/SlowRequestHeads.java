package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.SequencedSet;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Cuts off request heads that take too long. The JDK's server hands its executor one task per request as soon as
 * the first byte of the request has arrived. That task does the TLS handshake of a new connection, reads the head
 * of the request and then calls the handler, all on one thread. So from the start of the task to the handler the
 * head is being sent, and a head that takes too long is cut off by interrupting its thread: the read it waits in
 * then closes the connection, and the JDK's server forgets it. Once the handler is entered, nothing here touches
 * the request any more, however long its body or its answer takes.
 */
final class SlowRequestHeads implements AutoCloseable {
    private static final ScopedValue<UnfinishedHead> HEAD_OF_THE_REQUEST_ON_THIS_THREAD = ScopedValue.newInstance();

    private final RequestHeadLimits limits;
    private final long nanosForAHead;
    private final ScheduledThreadPoolExecutor cutsOffHeadsWhoseTimeIsUp;
    private final SequencedSet<UnfinishedHead> unfinishedHeadsOldestFirst = new LinkedHashSet<>();

    private static final class UnfinishedHead {
        private final SlowRequestHeads watchedBy;
        private final Thread readingIt;
        private ScheduledFuture<?> cutOffWhenItsTimeIsUp;
        private boolean cutOff;

        private UnfinishedHead(SlowRequestHeads watchedBy, Thread readingIt) {
            this.watchedBy = watchedBy;
            this.readingIt = readingIt;
        }
    }

    /** Tells the JDK's server to forget the connection of a request whose head was cut off. */
    static final class HeadWasCutOff extends IOException {
        private HeadWasCutOff() {
            super("The head of the request took too long and was cut off.");
        }
    }

    SlowRequestHeads(RequestHeadLimits limits) {
        this.limits = limits;
        this.nanosForAHead = inNanosAsFarAsTheyCount(limits.longestTimeForAHead());
        cutsOffHeadsWhoseTimeIsUp = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon().name("lean-http-cuts-off-slow-request-heads").factory());
        cutsOffHeadsWhoseTimeIsUp.setRemoveOnCancelPolicy(true);
    }

    /** A time longer than 292 years is one of 292 years. */
    private static long inNanosAsFarAsTheyCount(Duration time) {
        try {
            return time.toNanos();
        } catch (ArithmeticException moreThanALongHolds) {
            return Long.MAX_VALUE;
        }
    }

    /** The task of a request as the JDK's server hands it over, with its head watched while the task runs. */
    Runnable watchingTheHeadOf(Runnable requestAsTheJdkServerHandlesIt) {
        return () -> {
            UnfinishedHead head;
            try {
                head = headBegunOnThisThread();
            } catch (RejectedExecutionException theServerHasClosed) {
                return;
            }
            try {
                ScopedValue.where(HEAD_OF_THE_REQUEST_ON_THIS_THREAD, head).run(requestAsTheJdkServerHandlesIt);
            } finally {
                forget(head);
            }
        };
    }

    /**
     * Called where the handler is entered: from here on the head is complete and no longer watched. On a thread
     * whose head nobody watches this does nothing.
     */
    static void requireTheHeadOnThisThreadInTime() throws HeadWasCutOff {
        if (!HEAD_OF_THE_REQUEST_ON_THIS_THREAD.isBound()) {
            return;
        }
        UnfinishedHead head = HEAD_OF_THE_REQUEST_ON_THIS_THREAD.get();
        synchronized (head.watchedBy) {
            if (head.cutOff) {
                throw new HeadWasCutOff();
            }
            head.watchedBy.forget(head);
        }
    }

    @Override
    public void close() {
        cutsOffHeadsWhoseTimeIsUp.shutdownNow();
    }

    /**
     * When all places are taken, the oldest head goes: a person's request has its head complete within a moment,
     * so the oldest unfinished heads are those sent slowly on purpose, and the newest comes in.
     */
    private synchronized UnfinishedHead headBegunOnThisThread() {
        if (unfinishedHeadsOldestFirst.size() >= limits.mostUnfinishedHeadsAtOnce()) {
            cutOff(unfinishedHeadsOldestFirst.getFirst());
        }
        UnfinishedHead head = new UnfinishedHead(this, Thread.currentThread());
        head.cutOffWhenItsTimeIsUp = cutsOffHeadsWhoseTimeIsUp.schedule(() -> cutOffIfStillUnfinished(head),
                nanosForAHead, TimeUnit.NANOSECONDS);
        unfinishedHeadsOldestFirst.add(head);
        return head;
    }

    private synchronized void cutOffIfStillUnfinished(UnfinishedHead head) {
        if (unfinishedHeadsOldestFirst.contains(head)) {
            cutOff(head);
        }
    }

    private synchronized void cutOff(UnfinishedHead head) {
        forget(head);
        head.cutOff = true;
        head.readingIt.interrupt();
    }

    private synchronized void forget(UnfinishedHead head) {
        if (unfinishedHeadsOldestFirst.remove(head)) {
            head.cutOffWhenItsTimeIsUp.cancel(false);
        }
    }
}
