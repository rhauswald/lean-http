package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.Failure;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.StreamedBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What only a real socket shows: streams in both directions, a client that breaks off, the size cap. */
class JdkHttpServerTest {
    private static final int SIXTEEN_MEGABYTES = 16 * 1024 * 1024;
    private static final int MOST_BYTES_OF_THE_HEAD = 1000;
    /** The length of the chunk as four hexadecimal digits, and a line end before and after its bytes. */
    private static final int BYTES_FRAMING_A_CHUNK = 8;
    private static final InetSocketAddress ANY_FREE_LOOPBACK_PORT =
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);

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
                .convertingResultsWith(new NumbersAsText())
                .reportingFailuresTo(failure -> {
                });
    }

    private JdkHttpServer start(Configuration<String> configuration) throws IOException {
        server = JdkHttpServer.startHttp(configuration.build(), ANY_FREE_LOOPBACK_PORT);
        return server;
    }

    private static void writeGenerated(OutputStream out, long length) throws IOException {
        new Transfers().writeGenerated(length, out);
    }

    @Test
    void r6_an_upload_streams_through_a_stream_route_with_a_declared_length_and_chunked() throws IOException {
        start(configuration()
                .put("/uploads").allowedFor(anyone()).takingStream().returning(Long.class)
                .calling(Transfers.class, (transfers, call) -> transfers.count(call.body())));

        HttpURLConnection declared = Client.open(server, "PUT", "/uploads");
        declared.setDoOutput(true);
        declared.setFixedLengthStreamingMode((long) SIXTEEN_MEGABYTES);
        try (OutputStream out = declared.getOutputStream()) {
            writeGenerated(out, SIXTEEN_MEGABYTES);
        }
        HttpURLConnection chunked = Client.open(server, "PUT", "/uploads");
        chunked.setDoOutput(true);
        chunked.setChunkedStreamingMode(Transfers.CHUNK);
        try (OutputStream out = chunked.getOutputStream()) {
            writeGenerated(out, SIXTEEN_MEGABYTES + 3);
        }

        assertEquals(String.valueOf(SIXTEEN_MEGABYTES), Client.bodyText(declared));
        assertEquals(String.valueOf(SIXTEEN_MEGABYTES + 3), Client.bodyText(chunked));
    }

    @Test
    void r7_a_download_streams_with_a_known_length_and_chunked_with_an_unknown_one() throws IOException {
        start(configuration()
                .get("/downloads/known").allowedFor(anyone()).returningStream()
                .calling(Transfers.class, (transfers, call) -> StreamedBody.ofLength("application/octet-stream",
                        SIXTEEN_MEGABYTES, out -> transfers.writeGenerated(SIXTEEN_MEGABYTES, out)))
                .get("/downloads/unknown").allowedFor(anyone()).returningStream()
                .calling(Transfers.class, (transfers, call) -> StreamedBody.ofUnknownLength(
                        "application/octet-stream", out -> transfers.writeGenerated(SIXTEEN_MEGABYTES + 5, out))));

        HttpURLConnection known = Client.open(server, "GET", "/downloads/known");
        HttpURLConnection unknown = Client.open(server, "GET", "/downloads/unknown");

        assertEquals(String.valueOf(SIXTEEN_MEGABYTES), known.getHeaderField("Content-Length"));
        assertEquals(SIXTEEN_MEGABYTES, new Transfers().count(known.getInputStream()));
        assertEquals("chunked", unknown.getHeaderField("Transfer-Encoding"));
        assertNull(unknown.getHeaderField("Content-Length"));
        assertEquals(SIXTEEN_MEGABYTES + 5, new Transfers().count(unknown.getInputStream()));
    }

    @Test
    void r2_a_low_level_handler_streams_in_both_directions_at_once() throws IOException {
        start(configuration()
                .post("/echo").allowedFor(anyone()).handledBy(request -> Answer.status(200).withStream(
                        "application/octet-stream", OptionalLong.empty(), out -> request.body().transferTo(out))));
        byte[] sent = "a body that goes there and back again".repeat(1000).getBytes(StandardCharsets.UTF_8);

        HttpURLConnection echo = Client.open(server, "POST", "/echo");
        echo.setDoOutput(true);
        echo.setFixedLengthStreamingMode(sent.length);
        try (OutputStream out = echo.getOutputStream()) {
            out.write(sent);
        }

        try (InputStream answer = echo.getInputStream()) {
            assertEquals(new String(sent, StandardCharsets.UTF_8),
                    new String(answer.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void r7_a_client_that_breaks_off_mid_download_reaches_the_writer_as_an_io_exception() throws Exception {
        CompletableFuture<Long> writtenWhenBrokenOff = new CompletableFuture<>();
        CompletableFuture<Failure> reported = new CompletableFuture<>();
        start(configuration()
                .reportingFailuresTo(reported::complete)
                .get("/endless").allowedFor(anyone()).handledBy(request -> Answer.status(200).withStream(
                        "application/octet-stream", OptionalLong.empty(), out -> {
                            byte[] chunk = new byte[Transfers.CHUNK];
                            long written = 0;
                            try {
                                while (true) {
                                    out.write(chunk);
                                    written += chunk.length;
                                }
                            } catch (IOException brokenOff) {
                                writtenWhenBrokenOff.complete(written);
                                throw brokenOff;
                            }
                        })));
        int receivedByTheClient = 0;

        try (Socket client = new Socket(InetAddress.getLoopbackAddress(), server.address().getPort())) {
            client.getOutputStream().write("GET /endless HTTP/1.1\r\nHost: test\r\n\r\n".getBytes(
                    StandardCharsets.US_ASCII));
            byte[] buffer = new byte[Transfers.CHUNK];
            while (receivedByTheClient < 1_000_000) {
                receivedByTheClient += client.getInputStream().read(buffer);
            }
            client.setSoLinger(true, 0);
        }

        long writtenByTheServer = writtenWhenBrokenOff.get(30, TimeUnit.SECONDS);
        // The client also counts the head of the answer and the frame around each chunk, and it may hold a part of
        // the chunk whose write had not returned when the connection broke.
        long chunksReceived = receivedByTheClient / Transfers.CHUNK + 1;
        long notCountedByTheWriter = MOST_BYTES_OF_THE_HEAD + chunksReceived * BYTES_FRAMING_A_CHUNK
                + Transfers.CHUNK;
        assertTrue(writtenByTheServer >= receivedByTheClient - notCountedByTheWriter,
                writtenByTheServer + " written, " + receivedByTheClient + " received");
        Failure failure = reported.get(30, TimeUnit.SECONDS);
        assertEquals(Failure.Kind.WHILE_WRITING_ANSWER, failure.kind());
        assertInstanceOf(IOException.class, failure.exception());
    }

    @Test
    void r6_a_body_over_the_size_cap_is_answered_413_declared_or_chunked() throws IOException {
        start(configuration()
                .convertingBodiesWith(new TextAsIs())
                .limitingMappedBodiesTo(1000)
                .post("/text").allowedFor(anyone()).taking(String.class).returning(Long.class)
                .calling(Transfers.class, (transfers, call) -> (long) call.body().length()));

        HttpURLConnection declared = Client.open(server, "POST", "/text");
        declared.setDoOutput(true);
        declared.setFixedLengthStreamingMode(1500);
        try (OutputStream out = declared.getOutputStream()) {
            writeGenerated(out, 1500);
        }
        HttpURLConnection chunked = Client.open(server, "POST", "/text");
        chunked.setDoOutput(true);
        chunked.setChunkedStreamingMode(100);
        try (OutputStream out = chunked.getOutputStream()) {
            writeGenerated(out, 1500);
        }
        HttpURLConnection withinTheCap = Client.open(server, "POST", "/text");
        withinTheCap.setDoOutput(true);
        try (OutputStream out = withinTheCap.getOutputStream()) {
            writeGenerated(out, 1000);
        }

        assertEquals(413, declared.getResponseCode());
        assertEquals(413, chunked.getResponseCode());
        assertEquals("1000", Client.bodyText(withinTheCap));
    }

    @Test
    void r11_method_path_query_headers_and_sender_arrive_over_the_socket() throws IOException {
        start(configuration()
                .get("/notes/<name>").allowedFor(anyone()).handledBy(request -> Answer.status(200).withText(
                        "text/plain", String.join("|", request.request().pathPart("name").orElseThrow(),
                                request.request().queryParameter("q").orElseThrow(),
                                request.request().header("X-Test").orElseThrow(),
                                String.valueOf(request.request().sender().getAddress().isLoopbackAddress())))));

        HttpURLConnection connection = Client.open(server, "GET", "/notes/a%20b?q=%C3%A4");
        connection.setRequestProperty("X-Test", "yes");

        assertEquals("a b|ä|yes|true", Client.bodyText(connection));
        assertEquals("text/plain", connection.getHeaderField("Content-Type"));
    }
}
