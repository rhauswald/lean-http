package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.RequestCheck;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;

class R8ChecksBeforeRoutingTest {

    private static final RequestCheck ONLY_KNOWN_ORIGINS = request -> request.header("Origin")
            .filter(origin -> !origin.equals("https://notes.example"))
            .map(origin -> Answer.status(403).withText("text/plain", "origin not allowed"));

    private static final RequestCheck ONLY_SERVED_HOSTS = request -> request.header("Host")
            .filter(host -> !Set.of("notes.example", "localhost").contains(host))
            .map(host -> Answer.status(421));

    @Test
    void r8_checks_refuse_a_request_before_anything_else_happens_or_let_it_go_on() {
        AtomicInteger calls = new AtomicInteger();
        InMemoryServer server = serve(configuration(new Notes())
                .checkingBeforeRouting(ONLY_KNOWN_ORIGINS)
                .checkingBeforeRouting(ONLY_SERVED_HOSTS)
                .get("/notes").allowedFor(anyone()).returning(Integer.class)
                .calling(Notes.class, (n, c) -> calls.incrementAndGet()));

        ReceivedAnswer foreignOrigin = server.send(TestRequest.get("/notes")
                .withHeader("Origin", "https://evil.example"));
        ReceivedAnswer foreignHost = server.send(TestRequest.get("/notes").withHeader("Host", "other.example"));
        ReceivedAnswer unknownRouteFromForeignHost = server.send(TestRequest.get("/nowhere")
                .withHeader("Host", "other.example"));
        ReceivedAnswer allowed = server.send(TestRequest.get("/notes").withHeader("Origin", "https://notes.example")
                .withHeader("Host", "notes.example"));

        assertEquals(403, foreignOrigin.status());
        assertEquals("origin not allowed", foreignOrigin.bodyText());
        assertEquals(421, foreignHost.status());
        assertEquals(421, unknownRouteFromForeignHost.status());
        assertEquals(200, allowed.status());
        assertEquals(1, calls.get());
    }

    @Test
    void r8_a_check_that_throws_is_mapped_like_any_exception() {
        InMemoryServer server = serve(configuration()
                .checkingBeforeRouting(request -> {
                    throw new IllegalStateException("check broken");
                }));

        assertEquals(500, server.send(TestRequest.get("/anything")).status());
    }

    @Test
    void r8_a_check_that_lets_everything_go_on_changes_nothing() {
        InMemoryServer server = serve(configuration(new Notes())
                .checkingBeforeRouting(request -> Optional.empty())
                .get("/notes").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 0));

        assertEquals("0", server.send(TestRequest.get("/notes")).bodyText());
    }
}
