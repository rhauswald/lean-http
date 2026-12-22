package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.CallObserver;
import io.github.rhauswald.leanhttp.CallOutcome;
import io.github.rhauswald.leanhttp.CallRecord;
import io.github.rhauswald.leanhttp.CallStart;
import io.github.rhauswald.leanhttp.Failure;
import io.github.rhauswald.leanhttp.StreamedBody;
import io.github.rhauswald.leanhttp.access.CallerNotIdentified;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Caller.admins;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.ADMIN_TOKEN;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.bearer;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R9HooksAroundACallTest {

    private static final class History implements CallObserver<Caller> {
        final List<CallStart<Caller>> starts = new ArrayList<>();
        final List<CallRecord<Caller>> records = new ArrayList<>();

        @Override
        public void beforeCall(CallStart<Caller> start) {
            starts.add(start);
        }

        @Override
        public void afterCall(CallRecord<Caller> record) {
            records.add(record);
        }
    }

    static final class AuditUnavailable extends Exception {
        AuditUnavailable() {
            super("audit unavailable");
        }
    }

    @Test
    void r9_hooks_get_route_identity_outcome_and_duration_of_a_returned_call() {
        History history = new History();
        InMemoryServer server = serve(configuration(new Notes())
                .observingCallsWith(history)
                .get("/notes/<id>").allowedFor(admins()).returning(Integer.class).calling(Notes.class, (n, c) -> 1));

        server.send(TestRequest.get("/notes/7").withHeader("Authorization", bearer(ADMIN_TOKEN)));

        assertEquals("GET /notes/<id>", history.starts.getFirst().route());
        assertEquals(Optional.of(new Caller.Admin("ada")), history.starts.getFirst().caller());
        CallRecord<Caller> record = history.records.getFirst();
        assertEquals("GET /notes/<id>", record.route());
        assertEquals(Optional.empty(), record.key());
        assertEquals(Optional.of(new Caller.Admin("ada")), record.caller());
        assertInstanceOf(CallOutcome.Returned.class, record.outcome());
        assertTrue(record.duration().compareTo(Duration.ZERO) >= 0);
        assertEquals("/notes/7", record.request().path());
    }

    @Test
    void r9_a_refused_call_is_recorded_as_refused_and_the_before_hook_is_not_called() {
        History history = new History();
        InMemoryServer server = serve(configuration(new Notes())
                .observingCallsWith(history)
                .get("/admin").allowedFor(admins()).returning(Integer.class).calling(Notes.class, (n, c) -> 1));

        server.send(TestRequest.get("/admin"));

        assertTrue(history.starts.isEmpty());
        CallOutcome.Refused refused = assertInstanceOf(CallOutcome.Refused.class, history.records.getFirst().outcome());
        assertInstanceOf(CallerNotIdentified.class, refused.reason());
    }

    @Test
    void r9_a_call_that_threw_is_recorded_with_what_it_threw_and_the_key_of_its_address() {
        History history = new History();
        IllegalStateException thrown = new IllegalStateException("x");
        InMemoryServer server = serve(configuration(new Notes())
                .observingCallsWith(history)
                .convertingBodiesWith(new ToyConversions().reading(RpcMessage.class, RpcMessage::parse))
                .post("/rpc").routedByKey(RpcMessage.class, RpcMessage::function)
                .forKey("fail").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> {
                    throw thrown;
                })
                .endOfAddress());

        server.send(TestRequest.post("/rpc").withBody("fail\n"));

        CallRecord<Caller> record = history.records.getFirst();
        assertEquals(Optional.of("fail"), record.key());
        assertSame(thrown, assertInstanceOf(CallOutcome.Threw.class, record.outcome()).exception());
    }

    @Test
    void r9_a_before_hook_that_fails_prevents_the_call_and_is_mapped_like_any_exception() {
        AtomicInteger calls = new AtomicInteger();
        History history = new History();
        InMemoryServer server = serve(configuration(new Notes())
                .observingCallsWith(new CallObserver<>() {
                    @Override
                    public void beforeCall(CallStart<Caller> start) throws AuditUnavailable {
                        throw new AuditUnavailable();
                    }
                })
                .observingCallsWith(history)
                .mapping(AuditUnavailable.class, (exception, request) -> Answer.status(503))
                .get("/notes").allowedFor(anyone()).returning(Integer.class)
                .calling(Notes.class, (n, c) -> calls.incrementAndGet()));

        assertEquals(503, server.send(TestRequest.get("/notes")).status());
        assertEquals(0, calls.get());
        assertInstanceOf(AuditUnavailable.class,
                assertInstanceOf(CallOutcome.Threw.class, history.records.getFirst().outcome()).exception());
    }

    @Test
    void r9_a_streamed_answer_is_recorded_after_it_was_written_and_a_broken_off_one_as_threw() {
        History history = new History();
        InMemoryServer server = serve(configuration(new Notes())
                .observingCallsWith(history)
                .get("/download").allowedFor(anyone()).returningStream()
                .calling(Notes.class, (notes, call) -> StreamedBody.ofUnknownLength("text/plain", out -> {
                    assertEquals(history.starts.size() - 1, history.records.size(), "recorded only once written");
                    out.write(new byte[200]);
                })));

        server.send(TestRequest.get("/download"));
        server.sendBreakingOffAfter(TestRequest.get("/download"), 100);

        assertInstanceOf(CallOutcome.Returned.class, history.records.get(0).outcome());
        assertInstanceOf(IOException.class,
                assertInstanceOf(CallOutcome.Threw.class, history.records.get(1).outcome()).exception());
    }

    @Test
    void r9_an_after_hook_that_fails_is_reported_and_changes_nothing_in_the_answer() {
        List<Failure> reported = new ArrayList<>();
        InMemoryServer server = serve(configuration(new Notes())
                .reportingFailuresTo(reported::add)
                .observingCallsWith(new CallObserver<>() {
                    @Override
                    public void afterCall(CallRecord<Caller> record) {
                        throw new IllegalStateException("history full");
                    }
                })
                .get("/notes").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 5));

        assertEquals("5", server.send(TestRequest.get("/notes")).bodyText());
        assertEquals(Failure.Kind.IN_MAPPER_OR_OBSERVER, reported.getFirst().kind());
    }
}
