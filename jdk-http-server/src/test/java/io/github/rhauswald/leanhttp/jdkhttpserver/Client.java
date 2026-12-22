package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** The JDK's own client, never through a proxy. */
final class Client {
    private Client() {
    }

    static HttpURLConnection open(JdkHttpServer server, String method, String target) throws IOException {
        return open("http", server, method, target);
    }

    static HttpURLConnection open(String scheme, JdkHttpServer server, String method, String target)
            throws IOException {
        URI uri = URI.create(scheme + "://127.0.0.1:" + server.address().getPort() + target);
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
        connection.setRequestMethod(method);
        return connection;
    }

    static String bodyText(HttpURLConnection connection) throws IOException {
        InputStream body = connection.getResponseCode() < 400 ? connection.getInputStream()
                : connection.getErrorStream();
        if (body == null) {
            return "";
        }
        try (body) {
            return new String(body.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
