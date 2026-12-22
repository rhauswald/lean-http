package io.github.rhauswald.leanhttp.jdkhttpserver;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.github.rhauswald.leanhttp.server.RequestProcessor;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serves an application on the JDK's {@code com.sun.net.httpserver}, one virtual thread per request. To mount the
 * application on a server of your own, use {@link #handlerFor(RequestProcessor)}.
 */
public final class JdkHttpServer implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService executor;

    private JdkHttpServer(HttpServer server, RequestProcessor application) {
        this.server = server;
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        server.createContext("/", handlerFor(application));
        server.setExecutor(executor);
        server.start();
    }

    /** Port 0 picks a free port; {@link #address()} tells which. */
    public static JdkHttpServer startHttp(RequestProcessor application, InetSocketAddress address)
            throws IOException {
        return new JdkHttpServer(HttpServer.create(address, 0), application);
    }

    public static JdkHttpServer startHttps(RequestProcessor application, InetSocketAddress address,
                                           SSLContext tls) throws IOException {
        HttpsServer server = HttpsServer.create(address, 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        return new JdkHttpServer(server, application);
    }

    public static HttpHandler handlerFor(RequestProcessor application) {
        return new ExchangeHandler(application);
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    /** Stops at once: open connections are closed, requests in progress break off. */
    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
