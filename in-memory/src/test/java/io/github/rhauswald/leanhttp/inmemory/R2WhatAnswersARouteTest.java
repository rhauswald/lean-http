package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;

import static io.github.rhauswald.leanhttp.access.Rule.anyIdentifiedCaller;
import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.ADMIN_TOKEN;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.bearer;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;

class R2WhatAnswersARouteTest {

    @Test
    void r2_a_function_of_a_feature_gets_body_path_parts_query_and_caller_as_plain_values() {
        Notes notes = new Notes();
        InMemoryServer server = serve(configuration(notes)
                .post("/notebooks/<notebook>/notes").allowedFor(anyIdentifiedCaller())
                .taking(String.class).returning(String.class)
                .calling(Notes.class, (theNotes, call) -> {
                    int number = theNotes.add(call.body());
                    return call.pathPart("notebook") + " #" + number
                            + " tag=" + call.queryParameter("tag").orElse("none")
                            + " by " + call.caller().orElseThrow();
                }));

        ReceivedAnswer answer = server.send(TestRequest.post("/notebooks/home/notes?tag=shopping")
                .withHeader("Authorization", bearer(ADMIN_TOKEN))
                .withBody("buy milk"));

        assertEquals("home #1 tag=shopping by Admin[name=ada]", answer.bodyText());
        assertEquals("buy milk", notes.texts().getFirst());
    }

    @Test
    void r2_a_function_registered_without_result_is_called_and_answered_with_the_no_result_answer() {
        Notes notes = new Notes();
        notes.add("old");
        InMemoryServer server = serve(configuration(notes)
                .delete("/notes").allowedFor(anyone())
                        .callingWithoutResult(Notes.class, (theNotes, call) -> theNotes.clear()));

        ReceivedAnswer answer = server.send(TestRequest.delete("/notes"));

        assertEquals(200, answer.status());
        assertEquals(0, answer.body().length);
        assertEquals(0, notes.count());
    }

    @Test
    void r2_a_low_level_handler_reads_the_body_as_a_stream_and_sets_status_headers_and_a_streamed_answer() {
        InMemoryServer server = serve(configuration()
                .put("/raw/<name>").allowedFor(anyone()).handledBy(request -> {
                    byte[] received = request.body().readAllBytes();
                    String reply = request.request().pathPart("name").orElseThrow() + ":" + received.length
                            + ":" + request.request().header("X-Kind").orElse("?");
                    return Answer.status(207).withHeader("X-Handled", "yes").withStream("text/plain",
                            OptionalLong.empty(), out -> out.write(reply.getBytes(StandardCharsets.UTF_8)));
                }));

        ReceivedAnswer answer = server.send(TestRequest.put("/raw/blob").withHeader("X-Kind", "test")
                .withBodyStream(() -> new ByteArrayInputStream(new byte[1234])));

        assertEquals(207, answer.status());
        assertEquals("yes", answer.header("X-Handled").orElseThrow());
        assertEquals("blob:1234:test", answer.bodyText());
    }
}
