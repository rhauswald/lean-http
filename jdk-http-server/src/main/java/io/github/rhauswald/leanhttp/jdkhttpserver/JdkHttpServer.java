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
    private final WritesCutOffAtTheClose streamedAnswers = new WritesCutOffAtTheClose();
    private final SlowRequestHeads slowRequestHeads;

    private JdkHttpServer(HttpServer server, RequestProcessor application, RequestHeadLimits limits) {
        this.server = server;
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.slowRequestHeads = new SlowRequestHeads(limits);
        server.createContext("/", new ExchangeHandler(application, streamedAnswers));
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
        return new JdkHttpServer(HttpServer.create(address, 0), application, limits);
    }

    /** With {@link RequestHeadLimits#DEFAULT}. */
    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           SSLContext tls) throws IOException {
        return startHttps(application, address, tls, RequestHeadLimits.DEFAULT);
    }

    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           SSLContext tls, RequestHeadLimits limits) throws IOException {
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

    /** Whether {@link #closeLettingRequestsFinish} or {@link #close()} was called: no new request is taken. */
    public boolean closingHasBegun() {
        return closingHasBegun.get();
    }

    /**
     * Takes no new requests and waits until the application is done with every request under way, at most
     * {@code longestWait}. Streamed answers are cut off at once: their next write fails with an
     * {@code IOException}. Other answers under way have about a second to go out; then their connections are
     * closed. Nothing else is interrupted: a request the application is still working on goes on, and request
     * heads still being sent are cut off as before while the wait lasts. Can be called again, to wait longer; {@link #close()} ends
     * what is left at once.
     *
     * @return whether the application is done with every request
     */
    public boolean closeLettingRequestsFinish(Duration longestWait) {
        if (closingHasBegun.compareAndSet(false, true)) {
            streamedAnswers.cutOffEveryWrite();
            server.stop(SECONDS_ANSWERS_UNDER_WAY_HAVE_TO_GO_OUT);
        }
        boolean noneLeft = requestsUnderWay.noneLeftAfterWaitingAtMost(longestWait);
        if (noneLeft) {
            slowRequestHeads.close();
        }
        return noneLeft;
    }

    /** Stops at once: open connections are closed, requests in progress break off. */
    @Override
    public void close() {
        if (closingHasBegun.compareAndSet(false, true)) {
            streamedAnswers.cutOffEveryWrite();
            server.stop(0);
        }
        executor.shutdownNow();
        slowRequestHeads.close();
    }
}
