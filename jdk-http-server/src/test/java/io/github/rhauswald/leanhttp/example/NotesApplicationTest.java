package io.github.rhauswald.leanhttp.example;

import io.github.rhauswald.leanhttp.inmemory.InMemoryServer;
import io.github.rhauswald.leanhttp.inmemory.ReceivedAnswer;
import io.github.rhauswald.leanhttp.inmemory.TestRequest;
import io.github.rhauswald.leanhttp.jdkhttpserver.JdkHttpServer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The README's example, run in memory and once over a socket. */
class NotesApplicationTest {
    private final Notes notes = new Notes();
    private final Documents documents = new Documents();
    private final InMemoryServer server = InMemoryServer.serving(NotesApplication.configured(notes, documents,
            Map.of("admin-token", new Caller.Admin("ada"), "agent-token", new Caller.Agent("bot"))));

    private static TestRequest as(String token, TestRequest request) {
        return request.withHeader("Authorization", "Bearer " + token);
    }

    @Test
    void r13_an_agent_adds_a_note_through_the_rpc_address_and_an_admin_reads_it_by_path() {
        ReceivedAnswer added = server.send(as("agent-token", TestRequest.post("/rpc")
                .withBody("function: notes.add\nargument: water the plants")));
        ReceivedAnswer read = server.send(as("admin-token", TestRequest.get("/notes/1")));

        assertEquals("value: 1", added.bodyText());
        assertEquals("number: 1\ntext: water the plants\nauthor: bot", read.bodyText());
        assertEquals("no-store", read.header("Cache-Control").orElseThrow());
    }

    @Test
    void r13_each_route_and_key_keeps_its_own_rule() {
        assertEquals(403, server.send(as("agent-token", TestRequest.get("/notes/1"))).status());
        assertEquals(401, server.send(TestRequest.post("/rpc").withBody("function: notes.count")).status());
        assertEquals("value: 0", server.send(as("agent-token", TestRequest.post("/rpc")
                .withBody("function: notes.count"))).bodyText());
        assertEquals(403, server.send(as("admin-token", TestRequest.put("/documents/report.pdf")
                .withBody("%PDF"))).status());
        assertEquals(404, server.send(as("admin-token", TestRequest.get("/notes/9"))).status());
    }

    @Test
    void r13_an_agent_uploads_a_document_as_a_stream() {
        ReceivedAnswer stored = server.send(as("agent-token", TestRequest.put("/documents/report.pdf")
                .withBodyStream(() -> new ByteArrayInputStream(new byte[300_000]))));

        assertEquals("value: 300000", stored.bodyText());
        assertEquals(300_000, documents.sizeOf("report.pdf"));
    }

    @Test
    void r13_the_example_serves_over_a_socket_too() throws IOException {
        try (JdkHttpServer socketServer = JdkHttpServer.startHttp(NotesApplication.configured(notes, documents,
                Map.of("agent-token", new Caller.Agent("bot"))),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))) {
            HttpURLConnection connection = (HttpURLConnection) URI.create("http://127.0.0.1:"
                    + socketServer.address().getPort() + "/rpc").toURL().openConnection(Proxy.NO_PROXY);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer agent-token");
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write("function: notes.add\nargument: over the wire".getBytes(StandardCharsets.UTF_8));
            }

            try (InputStream in = connection.getInputStream()) {
                assertEquals("value: 1", new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }
}
