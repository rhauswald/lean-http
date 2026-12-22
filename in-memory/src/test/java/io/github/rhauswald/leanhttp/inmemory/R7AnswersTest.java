package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.StreamedBody;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R7AnswersTest {

    @Test
    void r7_a_function_result_becomes_the_body_with_the_content_type_of_its_conversion() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/count").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 3));

        ReceivedAnswer answer = server.send(TestRequest.get("/count"));

        assertEquals(200, answer.status());
        assertEquals("3", answer.bodyText());
        assertEquals("text/plain; charset=utf-8", answer.header("Content-Type").orElseThrow());
    }

    @Test
    void r7_a_function_writes_its_answer_as_a_stream_of_known_or_unknown_length() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/known").allowedFor(anyone()).returningStream()
                .calling(Notes.class, (notes, call) -> StreamedBody.ofLength("application/octet-stream", 5,
                        out -> out.write("12345".getBytes())))
                .get("/unknown").allowedFor(anyone()).returningStream()
                .calling(Notes.class, (notes, call) -> StreamedBody.ofUnknownLength("text/csv", out -> {
                    for (int line = 0; line < 3; line++) {
                        out.write(("line " + line + "\n").getBytes());
                    }
                })));

        ReceivedAnswer known = server.send(TestRequest.get("/known"));
        ReceivedAnswer unknown = server.send(TestRequest.get("/unknown"));

        assertEquals("12345", known.bodyText());
        assertEquals("application/octet-stream", known.header("Content-Type").orElseThrow());
        assertEquals("line 0\nline 1\nline 2\n", unknown.bodyText());
        assertEquals("text/csv", unknown.header("Content-Type").orElseThrow());
    }

    @Test
    void r7_when_the_client_breaks_off_the_writers_io_exception_reaches_the_function_which_knows_how_far_it_got() {
        AtomicLong written = new AtomicLong();
        AtomicReference<IOException> seenByTheFunction = new AtomicReference<>();
        InMemoryServer server = serve(configuration(new Notes())
                .get("/download").allowedFor(anyone()).returningStream()
                .calling(Notes.class, (notes, call) -> StreamedBody.ofUnknownLength("application/octet-stream",
                        out -> {
                            byte[] chunk = new byte[100];
                            try {
                                while (true) {
                                    out.write(chunk);
                                    written.addAndGet(chunk.length);
                                }
                            } catch (IOException brokenOff) {
                                seenByTheFunction.set(brokenOff);
                                throw brokenOff;
                            }
                        })));

        ReceivedAnswer answer = server.sendBreakingOffAfter(TestRequest.get("/download"), 1000);

        assertEquals(1000, written.get());
        assertEquals(1000, answer.body().length);
        assertTrue(answer.writeFailure().isPresent());
        assertEquals(answer.writeFailure().get(), seenByTheFunction.get());
    }

    @Test
    void r7_default_headers_are_set_once_and_overridable_per_route_and_by_the_answer_itself() {
        InMemoryServer server = serve(configuration(new Notes())
                .withDefaultAnswerHeader("Cache-Control", "no-store")
                .withDefaultAnswerHeader("X-Frame-Options", "DENY")
                .get("/plain").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 1)
                .get("/cached").allowedFor(anyone()).withAnswerHeader("Cache-Control", "max-age=60")
                .returning(Integer.class).calling(Notes.class, (n, c) -> 1)
                .get("/own").allowedFor(anyone()).withAnswerHeader("Cache-Control", "max-age=60")
                .handledBy(request -> Answer.status(200).withHeader("Cache-Control", "private")));

        ReceivedAnswer plain = server.send(TestRequest.get("/plain"));
        ReceivedAnswer cached = server.send(TestRequest.get("/cached"));
        ReceivedAnswer own = server.send(TestRequest.get("/own"));
        ReceivedAnswer notFound = server.send(TestRequest.get("/nowhere"));

        assertEquals("no-store", plain.header("Cache-Control").orElseThrow());
        assertEquals("max-age=60", cached.header("Cache-Control").orElseThrow());
        assertEquals("DENY", cached.header("X-Frame-Options").orElseThrow());
        assertEquals("private", own.header("Cache-Control").orElseThrow());
        assertEquals("no-store", notFound.header("Cache-Control").orElseThrow());
    }

    @Test
    void r7_a_function_returning_nothing_answers_200_with_an_empty_body_unless_configured_otherwise() {
        var withDefault = serve(configuration(new Notes())
                .post("/clear").allowedFor(anyone()).callingWithoutResult(Notes.class, (n, c) -> n.clear()));
        var withNoContent = serve(configuration(new Notes())
                .answeringNoResultWith(Answer.status(204))
                .post("/clear").allowedFor(anyone()).callingWithoutResult(Notes.class, (n, c) -> n.clear()));

        ReceivedAnswer byDefault = withDefault.send(TestRequest.post("/clear"));
        ReceivedAnswer configured = withNoContent.send(TestRequest.post("/clear"));

        assertEquals(200, byDefault.status());
        assertEquals(0, byDefault.body().length);
        assertEquals(204, configured.status());
    }
}
