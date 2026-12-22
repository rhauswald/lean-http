package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Failure;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.RouteNotFound;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R5FailuresTest {

    static class OrderProblem extends Exception {
        OrderProblem(String message) {
            super(message);
        }
    }

    static final class OrderNotFound extends OrderProblem {
        OrderNotFound() {
            super("secret detail: order 7 not in table orders_2026");
        }
    }

    @Test
    void r5_exceptions_are_mapped_by_type_most_specific_type_first() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/missing").allowedFor(anyone()).returning(String.class).calling(Notes.class, (n, c) -> {
                    throw new OrderNotFound();
                })
                .get("/problem").allowedFor(anyone()).returning(String.class).calling(Notes.class, (n, c) -> {
                    throw new OrderProblem("conflict");
                })
                .mapping(OrderProblem.class, (exception, request) -> Answer.status(409))
                .mapping(OrderNotFound.class, (exception, request) -> Answer.status(404)
                        .withText("text/plain", "no order at " + request.path())));

        ReceivedAnswer missing = server.send(TestRequest.get("/missing"));
        assertEquals(404, missing.status());
        assertEquals("no order at /missing", missing.bodyText());
        assertEquals(409, server.send(TestRequest.get("/problem")).status());
    }

    @Test
    void r5_everything_else_answers_500_without_revealing_the_exceptions_text() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/broken").allowedFor(anyone()).returning(String.class).calling(Notes.class, (n, c) -> {
                    throw new IllegalStateException("secret detail");
                }));

        ReceivedAnswer answer = server.send(TestRequest.get("/broken"));

        assertEquals(500, answer.status());
        assertFalse(answer.bodyText().contains("secret"));
        assertTrue(answer.headers().isEmpty() || !answer.headers().toString().contains("secret"));
    }

    @Test
    void r5_the_default_for_everything_else_is_replaceable() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/broken").allowedFor(anyone()).returning(String.class).calling(Notes.class, (n, c) -> {
                    throw new IllegalStateException("x");
                })
                .mapping(Exception.class, (exception, request) -> Answer.status(503)));

        assertEquals(503, server.send(TestRequest.get("/broken")).status());
    }

    @Test
    void r5_the_answer_for_an_unknown_route_is_replaceable() {
        InMemoryServer server = serve(configuration()
                .mapping(RouteNotFound.class, (exception, request) -> Answer.status(404)
                        .withText("text/plain", "nothing at " + request.path())));

        ReceivedAnswer answer = server.send(TestRequest.get("/nowhere"));

        assertEquals(404, answer.status());
        assertEquals("nothing at /nowhere", answer.bodyText());
    }

    @Test
    void r5_a_body_that_could_not_be_understood_is_an_ordinary_exception_answered_400() {
        InMemoryServer server = serve(configuration(new Notes())
                .post("/numbers").allowedFor(anyone()).taking(Integer.class).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> call.body() * 2));

        assertEquals("42", server.send(TestRequest.post("/numbers").withBody("21")).bodyText());
        assertEquals(400, server.send(TestRequest.post("/numbers").withBody("twenty-one")).status());
    }

    @Test
    void r5_failures_are_reported_to_the_logging_hook_with_the_request() {
        List<Failure> reported = new ArrayList<>();
        IllegalStateException thrown = new IllegalStateException("x");
        InMemoryServer server = serve(configuration(new Notes())
                .get("/broken").allowedFor(anyone()).returning(String.class).calling(Notes.class, (n, c) -> {
                    throw thrown;
                })
                .reportingFailuresTo(reported::add));

        server.send(TestRequest.get("/broken"));
        server.send(TestRequest.get("/nowhere"));

        assertEquals(2, reported.size());
        assertSame(thrown, reported.get(0).exception());
        assertEquals(Failure.Kind.ANSWERED_BY_DEFAULT, reported.get(0).kind());
        assertEquals("/broken", reported.get(0).request().path());
        assertEquals(Failure.Kind.ANSWERED_BY_ITS_MAPPER, reported.get(1).kind());
    }

    @Test
    void r5_by_default_failures_go_to_the_system_logger() {
        List<LogRecord> logged = new ArrayList<>();
        Logger logger = Logger.getLogger("io.github.rhauswald.leanhttp");
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(capture);
        logger.setUseParentHandlers(false);
        try {
            InMemoryServer server = InMemoryServer.serving(LeanHttp.forCallersOfType(Caller.class)
                    .withFeatures(new Notes())
                    .get("/broken").allowedFor(anyone()).callingWithoutResult(Notes.class, (n, c) -> {
                        throw new IllegalStateException("logged");
                    })
                    .build());

            server.send(TestRequest.get("/broken"));
        } finally {
            logger.removeHandler(capture);
            logger.setUseParentHandlers(true);
        }

        assertEquals(1, logged.size());
        assertEquals(Level.SEVERE, logged.getFirst().getLevel());
        assertEquals("logged", logged.getFirst().getThrown().getMessage());
    }
}
