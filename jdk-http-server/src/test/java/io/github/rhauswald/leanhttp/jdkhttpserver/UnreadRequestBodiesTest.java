package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.StreamedBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

import static io.github.rhauswald.leanhttp.access.Rule.anyIdentifiedCaller;
import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What is left of a request when its answer goes out. The answer does not wait for it; a connection with a part
 * of a request still unread ends after the answer.
 */
class UnreadRequestBodiesTest {
    private static final int TWENTY_SECONDS = 20_000;

    private JdkHttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.close();
        }
    }

    private static Configuration<String> configuration() {
        return LeanHttp.forCallersOfType(String.class)
                .withFeatures(new Transfers())
                .convertingBodiesWith(new TextAsIs())
                .convertingResultsWith(new NumbersAsText())
                .reportingFailuresTo(failure -> {
                });
    }

    private Socket connectedTo(Configuration<String> configuration) throws IOException {
        server = JdkHttpServer.startHttp(configuration.build(),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        Socket connection = new Socket(InetAddress.getLoopbackAddress(), server.address().getPort());
        connection.setSoTimeout(TWENTY_SECONDS);
        return connection;
    }

    private Socket connectedOverHttpsTo(Configuration<String> configuration, Path directory) throws Exception {
        ThrowawayCertificate certificate = ThrowawayCertificate.madeIn(directory);
        server = JdkHttpServer.startHttps(configuration.build(),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), certificate.forTheServer());
        Socket connection = certificate.forAClientTrustingOnlyIt().getSocketFactory()
                .createSocket(InetAddress.getLoopbackAddress(), server.address().getPort());
        connection.setSoTimeout(TWENTY_SECONDS);
        return connection;
    }

    private static Configuration<String> refusingWhoeverIsNotIdentified() {
        return configuration()
                .post("/notes").allowedFor(anyIdentifiedCaller()).taking(String.class).returning(Long.class)
                .calling(Transfers.class, (transfers, call) -> (long) call.body().length());
    }

    private static void send(Socket connection, String text) throws IOException {
        connection.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
        connection.getOutputStream().flush();
    }

    private static String headOfAPost(String path, int bodyLength) {
        return "POST " + path + " HTTP/1.1\r\nHost: test\r\nContent-Type: text/plain\r\nContent-Length: "
                + bodyLength + "\r\n\r\n";
    }

    /** The head line by line; a body of a declared length or in chunks is read past. */
    private static List<String> headOfTheAnswerRead(InputStream fromTheServer) throws IOException {
        List<String> lines = List.of(readUntil(fromTheServer, "\r\n\r\n").split("\r\n"));
        for (String line : lines) {
            String lowerCase = line.toLowerCase(Locale.ROOT);
            if (lowerCase.startsWith("content-length:")) {
                fromTheServer.readNBytes(Integer.parseInt(line.substring("content-length:".length()).strip()));
            }
            if (lowerCase.equals("transfer-encoding: chunked")) {
                for (int length = lengthOfTheNextChunk(fromTheServer); length > 0;
                     length = lengthOfTheNextChunk(fromTheServer)) {
                    fromTheServer.readNBytes(length + 2);
                }
                readUntil(fromTheServer, "\r\n");
            }
        }
        return lines;
    }

    private static int lengthOfTheNextChunk(InputStream fromTheServer) throws IOException {
        return Integer.parseInt(readUntil(fromTheServer, "\r\n").strip(), 16);
    }

    private static String readUntil(InputStream fromTheServer, String end) throws IOException {
        ByteArrayOutputStream read = new ByteArrayOutputStream();
        while (!read.toString(StandardCharsets.US_ASCII).endsWith(end)) {
            int next = fromTheServer.read();
            assertNotEquals(-1, next, "the server ended the connection after: " + read);
            read.write(next);
        }
        return read.toString(StandardCharsets.US_ASCII);
    }

    private static boolean endsTheConnection(List<String> headOfAnAnswer) {
        return headOfAnAnswer.stream().anyMatch(line -> line.equalsIgnoreCase("Connection: close"));
    }

    @Test
    void r11_a_request_refused_before_its_body_arrived_is_answered_without_waiting_and_its_connection_ends()
            throws IOException {
        try (Socket connection = connectedTo(refusingWhoeverIsNotIdentified())) {
            send(connection, headOfAPost("/notes", 48));

            List<String> head = headOfTheAnswerRead(connection.getInputStream());

            assertEquals("HTTP/1.1 401 Unauthorized", head.getFirst());
            assertTrue(endsTheConnection(head), head.toString());
        }
    }

    @Test
    void r11_over_https_too_a_request_refused_before_its_body_arrived_is_answered_and_its_connection_ends(
            @TempDir Path directory) throws Exception {
        try (Socket connection = connectedOverHttpsTo(refusingWhoeverIsNotIdentified(), directory)) {
            send(connection, headOfAPost("/notes", 48));

            List<String> head = headOfTheAnswerRead(connection.getInputStream());

            assertEquals("HTTP/1.1 401 Unauthorized", head.getFirst());
            assertTrue(endsTheConnection(head), head.toString());
        }
    }

    @Test
    void r11_a_request_refused_whose_body_arrived_with_its_head_keeps_its_connection_for_the_next_request()
            throws IOException {
        String body = "a body nobody reads, since nobody was identified";
        try (Socket connection = connectedTo(refusingWhoeverIsNotIdentified())) {
            InputStream fromTheServer = connection.getInputStream();

            send(connection, headOfAPost("/notes", body.length()) + body);
            List<String> first = headOfTheAnswerRead(fromTheServer);
            send(connection, headOfAPost("/notes", body.length()) + body);
            List<String> second = headOfTheAnswerRead(fromTheServer);

            assertEquals("HTTP/1.1 401 Unauthorized", first.getFirst());
            assertFalse(endsTheConnection(first), first.toString());
            assertEquals("HTTP/1.1 401 Unauthorized", second.getFirst());
            assertFalse(endsTheConnection(second), second.toString());
        }
    }

    @Test
    void r11_over_https_too_a_request_refused_whose_body_arrived_with_its_head_keeps_its_connection(
            @TempDir Path directory) throws Exception {
        String body = "a body nobody reads, since nobody was identified";
        try (Socket connection = connectedOverHttpsTo(refusingWhoeverIsNotIdentified(), directory)) {
            InputStream fromTheServer = connection.getInputStream();

            send(connection, headOfAPost("/notes", body.length()) + body);
            List<String> first = headOfTheAnswerRead(fromTheServer);
            send(connection, headOfAPost("/notes", body.length()) + body);
            List<String> second = headOfTheAnswerRead(fromTheServer);

            assertEquals("HTTP/1.1 401 Unauthorized", first.getFirst());
            assertFalse(endsTheConnection(first), first.toString());
            assertEquals("HTTP/1.1 401 Unauthorized", second.getFirst());
        }
    }

    @Test
    void r11_a_request_refused_before_its_body_in_chunks_was_read_is_answered_and_its_connection_ends()
            throws IOException {
        try (Socket connection = connectedTo(refusingWhoeverIsNotIdentified())) {
            send(connection, "POST /notes HTTP/1.1\r\nHost: test\r\nContent-Type: text/plain\r\n"
                    + "Transfer-Encoding: chunked\r\n\r\n5\r\nabcde\r\n0\r\n\r\n");

            List<String> head = headOfTheAnswerRead(connection.getInputStream());

            assertEquals("HTTP/1.1 401 Unauthorized", head.getFirst());
            assertTrue(endsTheConnection(head), head.toString());
        }
    }

    @Test
    void r11_a_request_refused_for_its_size_is_answered_and_then_its_connection_ends()
            throws IOException {
        // More than has arrived when the answer goes out, but no more than the JDK's server reads after it: with
        // bytes left unread at its end, a connection is reset, which may lose the answer on the way.
        int bodyLength = 32 * 1024;
        try (Socket connection = connectedTo(configuration()
                .limitingMappedBodiesTo(1000)
                .post("/notes").allowedFor(anyone()).taking(String.class).returning(Long.class)
                .calling(Transfers.class, (transfers, call) -> (long) call.body().length()))) {
            send(connection, headOfAPost("/notes", bodyLength));
            connection.getOutputStream().write(new byte[bodyLength]);
            connection.getOutputStream().flush();

            List<String> head = headOfTheAnswerRead(connection.getInputStream());

            assertEquals("HTTP/1.1 413 Request Entity Too Large", head.getFirst());
            assertTrue(endsTheConnection(head), head.toString());
            assertEquals(-1, connection.getInputStream().read());
        }
    }

    @Test
    void r11_a_streamed_answer_ends_its_connection_only_when_its_writer_may_still_read_the_request()
            throws IOException {
        String body = "a body that goes there and back again";
        try (Socket connection = connectedTo(configuration()
                .post("/echo").allowedFor(anyone()).handledBy(request -> Answer.status(200).withStream(
                        "text/plain", OptionalLong.empty(), out -> request.body().transferTo(out)))
                .post("/count").allowedFor(anyone()).takingStream().returningStream()
                .calling(Transfers.class, (transfers, call) -> {
                    long counted = transfers.count(call.body());
                    return StreamedBody.ofUnknownLength("text/plain",
                            out -> out.write(String.valueOf(counted).getBytes(StandardCharsets.US_ASCII)));
                })
                .get("/download").allowedFor(anyone()).returningStream()
                .calling(Transfers.class, (transfers, call) -> StreamedBody.ofUnknownLength("text/plain",
                        out -> transfers.writeGenerated(100, out))))) {
            InputStream fromTheServer = connection.getInputStream();

            send(connection, "GET /download HTTP/1.1\r\nHost: test\r\n\r\n");
            List<String> withoutABody = headOfTheAnswerRead(fromTheServer);
            send(connection, headOfAPost("/count", body.length()) + body);
            List<String> readBeforeTheAnswer = headOfTheAnswerRead(fromTheServer);
            send(connection, headOfAPost("/echo", body.length()) + body);
            List<String> readWhileAnswering = headOfTheAnswerRead(fromTheServer);

            assertEquals("HTTP/1.1 200 OK", withoutABody.getFirst());
            assertFalse(endsTheConnection(withoutABody), withoutABody.toString());
            assertEquals("HTTP/1.1 200 OK", readBeforeTheAnswer.getFirst());
            assertFalse(endsTheConnection(readBeforeTheAnswer), readBeforeTheAnswer.toString());
            assertEquals("HTTP/1.1 200 OK", readWhileAnswering.getFirst());
            assertTrue(endsTheConnection(readWhileAnswering), readWhileAnswering.toString());
            assertEquals(-1, fromTheServer.read());
        }
    }
}
