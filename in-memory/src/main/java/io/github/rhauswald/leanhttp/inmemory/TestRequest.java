package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Headers;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/**
 * An immutable request to send in memory. The target may carry a query: {@code get("/notes?tag=home")}; path and
 * query are given as they would travel, percent-encoded.
 */
public final class TestRequest {
    private static final InetSocketAddress LOOPBACK_SENDER = new InetSocketAddress(InetAddress.getLoopbackAddress(),
            50_000);

    private final String method;
    private final String target;
    private final Headers headers;
    private final Supplier<InputStream> body;
    private final InetSocketAddress sender;

    private TestRequest(String method, String target, Headers headers, Supplier<InputStream> body,
                        InetSocketAddress sender) {
        this.method = method;
        this.target = target;
        this.headers = headers;
        this.body = body;
        this.sender = sender;
    }

    public static TestRequest method(String method, String target) {
        return new TestRequest(method, target, Headers.none(), InputStream::nullInputStream, LOOPBACK_SENDER);
    }

    public static TestRequest get(String target) {
        return method("GET", target);
    }

    public static TestRequest post(String target) {
        return method("POST", target);
    }

    public static TestRequest put(String target) {
        return method("PUT", target);
    }

    public static TestRequest patch(String target) {
        return method("PATCH", target);
    }

    public static TestRequest delete(String target) {
        return method("DELETE", target);
    }

    public TestRequest withHeader(String name, String value) {
        return new TestRequest(method, target, headers.adding(name, value), body, sender);
    }

    /** The body as UTF-8 text, with its {@code Content-Length}. */
    public TestRequest withBody(String text) {
        return withBody(text.getBytes(StandardCharsets.UTF_8));
    }

    /** The body as bytes, with its {@code Content-Length}. */
    public TestRequest withBody(byte[] bytes) {
        byte[] copy = bytes.clone();
        return new TestRequest(method, target, headers.replacing("Content-Length", String.valueOf(copy.length)),
                () -> new ByteArrayInputStream(copy), sender);
    }

    /** A body read from a fresh stream each time the request is sent; no {@code Content-Length} is added. */
    public TestRequest withBodyStream(Supplier<InputStream> streams) {
        return new TestRequest(method, target, headers, streams, sender);
    }

    public TestRequest from(InetSocketAddress otherSender) {
        return new TestRequest(method, target, headers, body, otherSender);
    }

    String method() {
        return method;
    }

    String rawPath() {
        int question = target.indexOf('?');
        return question < 0 ? target : target.substring(0, question);
    }

    String rawQuery() {
        int question = target.indexOf('?');
        return question < 0 ? "" : target.substring(question + 1);
    }

    Headers headers() {
        return headers;
    }

    InputStream openBody() {
        return body.get();
    }

    InetSocketAddress sender() {
        return sender;
    }

    @Override
    public String toString() {
        return method + " " + target;
    }
}
