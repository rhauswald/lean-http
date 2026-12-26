package io.github.rhauswald.leanhttp.jdkhttpserver;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpsExchange;
import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.AnswerBody;
import io.github.rhauswald.leanhttp.Headers;
import io.github.rhauswald.leanhttp.server.ReceivedRequest;
import io.github.rhauswald.leanhttp.server.RequestProcessor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Hands each exchange to the application and writes its answer. */
final class ExchangeHandler implements HttpHandler {
    private static final Set<String> HEADERS_THE_SERVER_SETS = Set.of("content-length", "transfer-encoding");
    private static final long NO_BODY = -1;
    private static final long CHUNKED = 0;
    private static final int MOST_BYTES_OF_A_REQUEST_READ_ONLY_TO_ANSWER_IT = 64 * 1024;

    private final RequestProcessor application;
    private final WritesCutOffAtTheClose streamedAnswers;
    private final Optional<CertificateOfNewConnections> certificateOfNewConnections;

    ExchangeHandler(RequestProcessor application, WritesCutOffAtTheClose streamedAnswers,
                    Optional<CertificateOfNewConnections> certificateOfNewConnections) {
        this.application = application;
        this.streamedAnswers = streamedAnswers;
        this.certificateOfNewConnections = certificateOfNewConnections;
    }

    @Override
    public void handle(HttpExchange exchange) throws SlowRequestHeads.HeadWasCutOff {
        SlowRequestHeads.requireTheHeadOnThisThreadInTime();
        try (exchange) {
            RequestBodyKnowingItsEnd requestBody = RequestBodyKnowingItsEnd.of(exchange);
            Answer answer = application.answerTo(received(exchange, requestBody));
            answer.headers().forEach((name, values) -> {
                if (!HEADERS_THE_SERVER_SETS.contains(name.toLowerCase(Locale.ROOT))) {
                    exchange.getResponseHeaders().put(name, values);
                }
            });
            if (restOfTheRequestStaysUnread(requestBody, answer) || showsACertificateThatChangedSince(exchange)) {
                exchange.getResponseHeaders().set("Connection", "close");
            }
            long length = lengthToSend(answer, exchange.getRequestMethod());
            exchange.sendResponseHeaders(answer.status(), length);
            if (length != NO_BODY) {
                try (OutputStream out = bodyOf(answer, exchange)) {
                    answer.body().writeTo(out);
                }
            }
        } catch (IOException | RuntimeException connectionBrokenOff) {
            // A broken-off writer was already reported by the application; closing the exchange is all that is left.
        }
    }

    /**
     * Such a connection was made before the certificate changed; closed after the answer, its client connects
     * anew and meets the new one.
     */
    private boolean showsACertificateThatChangedSince(HttpExchange exchange) {
        return certificateOfNewConnections.isPresent() && exchange instanceof HttpsExchange overHttps
                && !certificateOfNewConnections.get().isShownOnTheConnectionOf(overHttps.getSSLSession());
    }

    /** An answer held in memory has its moment to go out at the close; a stream may never end by itself. */
    private OutputStream bodyOf(Answer answer, HttpExchange exchange) {
        return answer.body() instanceof AnswerBody.Streamed
                ? streamedAnswers.cutOffAtTheClose(exchange.getResponseBody())
                : exchange.getResponseBody();
    }

    /**
     * The JDK's server reads what is left of a request after its answer went out. When the next request of the
     * connection has arrived by then, it reads that one along with it and never notices it. So what is left is
     * read before the answer goes out, and the connection ends after the answer when more is left than is worth
     * reading, or when the answer is a stream, whose writer may still read the request.
     */
    private static boolean restOfTheRequestStaysUnread(RequestBodyKnowingItsEnd requestBody, Answer answer) {
        if (requestBody.wasReadToItsEnd()) {
            return false;
        }
        return answer.body() instanceof AnswerBody.Streamed
                || !requestBody.readRestOfAtMost(MOST_BYTES_OF_A_REQUEST_READ_ONLY_TO_ANSWER_IT);
    }

    private static ReceivedRequest received(HttpExchange exchange, InputStream body) {
        URI uri = exchange.getRequestURI();
        return new ReceivedRequest(exchange.getRequestMethod(),
                Objects.requireNonNullElse(uri.getRawPath(), "/"),
                Objects.requireNonNullElse(uri.getRawQuery(), ""),
                Headers.of(exchange.getRequestHeaders()),
                body,
                exchange.getRemoteAddress());
    }

    private static long lengthToSend(Answer answer, String method) {
        int status = answer.status();
        if (method.equals("HEAD") || status == 204 || status == 304 || status < 200) {
            return NO_BODY;
        }
        if (answer.body() instanceof AnswerBody.Streamed streamed && streamed.length().isEmpty()) {
            return CHUNKED;
        }
        long known = answer.body().length().orElseThrow();
        return known == 0 ? NO_BODY : known;
    }
}
