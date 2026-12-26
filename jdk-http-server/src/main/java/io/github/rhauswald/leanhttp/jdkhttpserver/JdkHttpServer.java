package io.github.rhauswald.leanhttp.jdkhttpserver;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.github.rhauswald.leanhttp.server.RequestProcessor;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Serves an application on the JDK's {@code com.sun.net.httpserver}, one virtual thread per request. To mount the
 * application on a server of your own, use {@link #handlerFor(RequestProcessor)}.
 */
public final class JdkHttpServer implements AutoCloseable {
    private static final int SECONDS_ANSWERS_UNDER_WAY_HAVE_TO_GO_OUT = 1;

    private final HttpServer server;
    private final ExecutorService executor;
    private final RequestsUnderWay requestsUnderWay = new RequestsUnderWay();
    private final AtomicBoolean closingHasBegun = new AtomicBoolean();
    private final AtomicBoolean everyConnectionIsClosed = new AtomicBoolean();
    private final WritesCutOffAtTheClose writesToTheNetwork = new WritesCutOffAtTheClose();
    private final RequestHeadLimits limits;
    private final SlowRequestHeads slowRequestHeads;

    private JdkHttpServer(HttpServer server, RequestProcessor application, RequestHeadLimits limits) {
        this.server = server;
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.limits = limits;
        this.slowRequestHeads = new SlowRequestHeads(limits);
        server.createContext("/", new ExchangeHandler(application, writesToTheNetwork));
        server.setExecutor(requestsUnderWay.countingEachRequestStartedBy(
                request -> executor.execute(slowRequestHeads.watchingTheHeadOf(request))));
        server.start();
    }

    /** With {@link RequestHeadLimits#DEFAULT}. Port 0 picks a free port; {@link #address()} tells which. */
    public static JdkHttpServer startHttp(RequestProcessor application, InetSocketAddress address)
            throws IOException {
        return startHttp(application, address, RequestHeadLimits.DEFAULT);
    }

    public static JdkHttpServer startHttp(RequestProcessor application, InetSocketAddress address,
                                          RequestHeadLimits limits) throws IOException {
        Objects.requireNonNull(limits, "limits");
        return new JdkHttpServer(HttpServer.create(address, 0), application, limits);
    }

    /** With {@link RequestHeadLimits#DEFAULT}. */
    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           SSLContext tls) throws IOException {
        return startHttps(application, address, tls, RequestHeadLimits.DEFAULT);
    }

    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           SSLContext tls, RequestHeadLimits limits) throws IOException {
        Objects.requireNonNull(limits, "limits");
        HttpsServer server = HttpsServer.create(address, 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        return new JdkHttpServer(server, application, limits);
    }

    public static HttpHandler handlerFor(RequestProcessor application) {
        return new ExchangeHandler(application, new WritesCutOffAtTheClose());
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    RequestHeadLimits limitsOnRequestHeads() {
        return limits;
    }

    /**
     * Whether {@link #closeLettingRequestsFinish} or {@link #close()} was called. From then on no request reaches
     * the application: no new connection is taken, and a request that arrives on an open one has its connection
     * closed without an answer.
     */
    public boolean closingHasBegun() {
        return closingHasBegun.get();
    }

    /**
     * Takes no new requests and waits until the application is done with every request under way, at most
     * {@code longestWait}. Meanwhile answers under way have about a second to go out; then their connections are
     * closed, and what the application still writes fails with an {@code IOException}. A write that waits for
     * its client when the second is over is ended, so that a client that stopped reading holds nothing. Nothing
     * else is interrupted: a request the application is still working on goes on. A request whose head is still
     * being sent when the second is over is closed with the other connections. Can be called again, to wait
     * longer; {@link #close()} ends what is left at once.
     *
     * <p>An interrupt ends the wait, and the thread stays interrupted; the second for the answers goes on.
     *
     * @return whether the application is done with every request; it is not called again then
     */
    public boolean closeLettingRequestsFinish(Duration longestWait) {
        if (closingHasBegun.compareAndSet(false, true)) {
            requestsUnderWay.takeNoMore();
            // On a thread of its own: the JDK's stop takes its second whoever waits, and an interrupt of its
            // caller would end that second early and be lost.
            Thread.ofVirtual().name("lean-http-gives-answers-their-second")
                    .start(() -> server.stop(SECONDS_ANSWERS_UNDER_WAY_HAVE_TO_GO_OUT));
            Thread.ofVirtual().name("lean-http-cuts-off-writes-after-their-second")
                    .start(this::cutOffEveryWriteOnceTheSecondIsOver);
        }
        if (!requestsUnderWay.noneLeftAfterWaitingAtMost(longestWait)) {
            return false;
        }
        closeEveryConnection();
        slowRequestHeads.close();
        return true;
    }

    /** Stops at once: open connections are closed, requests in progress break off. */
    @Override
    public void close() {
        closingHasBegun.set(true);
        requestsUnderWay.takeNoMore();
        // Before the connections are closed: over HTTPS that waits for every write under way.
        writesToTheNetwork.cutOffEveryWrite();
        executor.shutdownNow();
        closeEveryConnection();
        slowRequestHeads.close();
    }

    private void cutOffEveryWriteOnceTheSecondIsOver() {
        try {
            Thread.sleep(Duration.ofSeconds(SECONDS_ANSWERS_UNDER_WAY_HAVE_TO_GO_OUT));
        } catch (InterruptedException nobodyInterruptsThisThread) {
            // The writes are cut off all the same.
        }
        writesToTheNetwork.cutOffEveryWrite();
    }

    /** Also while the JDK's server gives answers their second: that second ends here. */
    private void closeEveryConnection() {
        if (everyConnectionIsClosed.compareAndSet(false, true)) {
            // The JDK's stop loses an interrupt of its caller.
            boolean interrupted = Thread.interrupted();
            try {
                server.stop(0);
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
