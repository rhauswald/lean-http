package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Headers;
import io.github.rhauswald.leanhttp.server.ReceivedRequest;
import io.github.rhauswald.leanhttp.server.RequestProcessor;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;

class R11ServersTest {

    /**
     * The whole adapter of an application with its own listener, here one that receives a request as one line of
     * text ("METHOD target body") and wants "status body" back.
     */
    record OneLineAdapter(RequestProcessor application) {
        String answer(String line, InetSocketAddress sender) throws IOException {
            String[] parts = line.split(" ", 3);
            String target = parts[1];
            int question = target.indexOf('?');
            byte[] body = parts.length > 2 ? parts[2].getBytes(StandardCharsets.UTF_8) : new byte[0];
            ReceivedRequest request = new ReceivedRequest(parts[0],
                    question < 0 ? target : target.substring(0, question),
                    question < 0 ? "" : target.substring(question + 1),
                    Headers.none(), new ByteArrayInputStream(body), sender);
            Answer answer = application.answerTo(request);
            ByteArrayOutputStream answerBody = new ByteArrayOutputStream();
            answer.body().writeTo(answerBody);
            return answer.status() + " " + answerBody.toString(StandardCharsets.UTF_8);
        }
    }

    @Test
    void r11_the_in_memory_server_hands_method_path_query_headers_body_and_sender_to_the_application() {
        InetSocketAddress sender = new InetSocketAddress("192.0.2.1", 1234);
        InMemoryServer server = InMemoryServer.serving(configuration()
                .route("REPORT", "/a b/<part>").allowedFor(anyone()).handledBy(request -> {
                    var received = request.request();
                    String text = String.join("|", received.method(), received.path(),
                            received.pathPart("part").orElseThrow(), received.query().get("q").toString(),
                            received.queryParameter("e").orElseThrow(), received.header("x-one").orElseThrow(),
                            received.sender().toString(),
                            new String(request.body().readAllBytes(), StandardCharsets.UTF_8));
                    return Answer.status(200).withText("text/plain", text);
                }).build());

        ReceivedAnswer answer = server.send(TestRequest.method("REPORT", "/a%20b/c%2Fd?q=1&q=2&e=%C3%A4+x")
                .withHeader("X-One", "1").withBody("body").from(sender));

        assertEquals(String.join("|", "REPORT", "/a%20b/c%2Fd", "c/d", "[1, 2]", "ä x", "1", sender.toString(),
                "body"), answer.bodyText());
    }

    @Test
    void r11_an_adapter_of_ones_own_is_a_small_piece_of_code() throws IOException {
        OneLineAdapter adapter = new OneLineAdapter(configuration(new Notes())
                .post("/notes").allowedFor(anyone()).taking(String.class).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> notes.add(call.body()))
                .build());
        InetSocketAddress sender = new InetSocketAddress("192.0.2.1", 1234);

        assertEquals("200 1", adapter.answer("POST /notes buy milk", sender));
        assertEquals("404 ", adapter.answer("GET /nowhere", sender));
    }

    @Test
    void r11_the_in_memory_server_takes_the_same_processing_as_any_server() {
        InMemoryServer server = serve(configuration(new Notes())
                .withDefaultAnswerHeader("Cache-Control", "no-store")
                .get("/count").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 0));

        ReceivedAnswer answer = server.send(TestRequest.get("/count"));

        assertEquals("no-store", answer.header("Cache-Control").orElseThrow());
        assertEquals("0", answer.bodyText());
    }
}
