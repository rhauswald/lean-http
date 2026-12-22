package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.StreamedBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sends 512 MB each way through stream routes over a real socket, in a JVM whose heap is capped at 32 MB (a Maven
 * Surefire run of its own, see this module's pom). Holding the body anywhere would end in an OutOfMemoryError.
 */
class FiveHundredTwelveMegabytesUnderA32MegabyteHeapTest {
    private static final long FIVE_HUNDRED_TWELVE_MEGABYTES = 512L * 1024 * 1024;
    private static final long THIRTY_TWO_MEGABYTES = 32L * 1024 * 1024;

    private JdkHttpServer server;

    @BeforeEach
    void start() throws IOException {
        assertTrue(Runtime.getRuntime().maxMemory() <= THIRTY_TWO_MEGABYTES,
                "the heap must be capped; this test runs in the small-heap execution only");
        server = JdkHttpServer.startHttp(LeanHttp.forCallersOfType(String.class)
                .withFeatures(new Transfers())
                .convertingResultsWith(new NumbersAsText())
                .reportingFailuresTo(failure -> {
                })
                .put("/uploads").allowedFor(anyone()).takingStream().returning(Long.class)
                .calling(Transfers.class, (transfers, call) -> transfers.count(call.body()))
                .get("/downloads").allowedFor(anyone()).returningStream()
                .calling(Transfers.class, (transfers, call) -> StreamedBody.ofLength(
                        "application/octet-stream", FIVE_HUNDRED_TWELVE_MEGABYTES,
                        out -> transfers.writeGenerated(FIVE_HUNDRED_TWELVE_MEGABYTES, out)))
                .build(), new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void r6_an_upload_of_512_megabytes_streams_through_a_32_megabyte_heap() throws IOException {
        HttpURLConnection upload = Client.open(server, "PUT", "/uploads");
        upload.setDoOutput(true);
        upload.setFixedLengthStreamingMode(FIVE_HUNDRED_TWELVE_MEGABYTES);
        try (OutputStream out = upload.getOutputStream()) {
            new Transfers().writeGenerated(FIVE_HUNDRED_TWELVE_MEGABYTES, out);
        }

        assertEquals(String.valueOf(FIVE_HUNDRED_TWELVE_MEGABYTES), Client.bodyText(upload));
    }

    @Test
    void r7_a_download_of_512_megabytes_streams_through_a_32_megabyte_heap() throws IOException {
        HttpURLConnection download = Client.open(server, "GET", "/downloads");

        try (InputStream in = download.getInputStream()) {
            assertEquals(FIVE_HUNDRED_TWELVE_MEGABYTES, new Transfers().count(in));
        }
    }
}
