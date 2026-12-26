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
import java.util.Optional;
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
    private final Optional<CertificateOfNewConnections> certificateOfNewConnections;

    private JdkHttpServer(HttpServer server, RequestProcessor application, RequestHeadLimits limits,
                          Optional<CertificateOfNewConnections> certificateOfNewConnections) {
        this.server = server;
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.slowRequestHeads = new SlowRequestHeads(limits);
        this.certificateOfNewConnections = certificateOfNewConnections;
        server.createContext("/", new ExchangeHandler(application, streamedAnswers, certificateOfNewConnections));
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
        return new JdkHttpServer(HttpServer.create(address, 0), application, limits, Optional.empty());
    }

    /** With {@link RequestHeadLimits#DEFAULT}. The certificate can be changed while the server runs. */
    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           CertificateAndKey certificate) throws IOException {
        return startHttps(application, address, certificate, RequestHeadLimits.DEFAULT);
    }

    /**
     * The certificate can be changed while the server runs.
     *
     * @throws IllegalArgumentException when HTTPS cannot be served with the certificate and key
     */
    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           CertificateAndKey certificate, RequestHeadLimits limits)
            throws IOException {
        CertificateOfNewConnections certificateOfNewConnections = new CertificateOfNewConnections(certificate);
        return startHttps(application, address, certificateOfNewConnections.contextForTheJdkServer(), limits,
                Optional.of(certificateOfNewConnections));
    }

    /** With {@link RequestHeadLimits#DEFAULT}, for an application that sets TLS up itself. */
    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           SSLContext tls) throws IOException {
        return startHttps(application, address, tls, RequestHeadLimits.DEFAULT);
    }

    /** For an application that sets TLS up itself; what such a server shows cannot be changed while it runs. */
    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           SSLContext tls, RequestHeadLimits limits) throws IOException {
        return startHttps(application, address, tls, limits, Optional.empty());
    }

    private static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                            SSLContext tls, RequestHeadLimits limits,
                                            Optional<CertificateOfNewConnections> certificateOfNewConnections)
            throws IOException {
        HttpsServer server = HttpsServer.create(address, 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        return new JdkHttpServer(server, application, limits, certificateOfNewConnections);
    }

    public static HttpHandler handlerFor(RequestProcessor application) {
        return new ExchangeHandler(application, new WritesCutOffAtTheClose(), Optional.empty());
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    /**
     * Every connection made from now on shows the new certificate, and none of them can resume a TLS session of
     * the old one. A connection made before keeps the old certificate: a request under way on it is answered on
     * it, and the connection is closed after the first answer whose head goes out after the change, so that its
     * client connects anew.
     *
     * @throws IllegalArgumentException when HTTPS cannot be served with the certificate and key; the old one stays
     * @throws IllegalStateException    on a server that was not started with a {@link CertificateAndKey}
     */
    public void changeCertificateForNewConnections(CertificateAndKey newCertificate) {
        certificateOfNewConnections.orElseThrow(() -> new IllegalStateException(
                "Only a server started with a certificate and its key can change it.")).change(newCertificate);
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
