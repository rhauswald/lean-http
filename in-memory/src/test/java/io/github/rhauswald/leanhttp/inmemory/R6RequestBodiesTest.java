package io.github.rhauswald.leanhttp.inmemory;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Caller.admins;
import static io.github.rhauswald.leanhttp.inmemory.Caller.agents;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.AGENT_TOKEN;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.bearer;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class R6RequestBodiesTest {
    private static final int ONE_MEGABYTE = 1024 * 1024;

    private static InMemoryServer lengthOfMappedText(int capOrMinusOne) {
        var configuration = configuration(new Notes())
                .post("/text").allowedFor(anyone()).taking(String.class).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> call.body().length());
        return serve(capOrMinusOne < 0 ? configuration : configuration.limitingMappedBodiesTo(capOrMinusOne));
    }

    @Test
    void r6_a_mapped_body_is_read_as_text_up_to_a_default_cap_of_one_megabyte() {
        InMemoryServer server = lengthOfMappedText(-1);

        assertEquals(String.valueOf(ONE_MEGABYTE),
                server.send(TestRequest.post("/text").withBody("x".repeat(ONE_MEGABYTE))).bodyText());
        assertEquals(413, server.send(TestRequest.post("/text").withBody("x".repeat(ONE_MEGABYTE + 1))).status());
    }

    @Test
    void r6_the_cap_is_configurable_and_also_holds_when_no_length_is_declared() {
        InMemoryServer server = lengthOfMappedText(10);
        CountingInputStream undeclared = new CountingInputStream(1_000_000);

        assertEquals("10", server.send(TestRequest.post("/text").withBody("0123456789")).bodyText());
        assertEquals(413, server.send(TestRequest.post("/text").withBodyStream(() -> undeclared)).status());
        assertEquals(11, undeclared.bytesRead(), "reads no more than the cap plus one byte");
    }

    @Test
    void r6_a_declared_length_over_the_cap_is_refused_without_reading() {
        InMemoryServer server = lengthOfMappedText(10);
        CountingInputStream body = new CountingInputStream(1000);

        int status = server.send(TestRequest.post("/text").withHeader("Content-Length", "1000")
                .withBodyStream(() -> body)).status();

        assertEquals(413, status);
        assertEquals(0, body.bytesRead());
    }

    @Test
    void r6_a_mapped_body_honours_the_charset_of_its_content_type() {
        InMemoryServer server = serve(configuration(new Notes())
                .post("/text").allowedFor(anyone()).taking(String.class).returning(String.class)
                .calling(Notes.class, (notes, call) -> call.body()));

        String answer = server.send(TestRequest.post("/text")
                .withHeader("Content-Type", "text/plain; charset=ISO-8859-1")
                .withBody(new byte[]{(byte) 0xE4})).bodyText();

        assertEquals("ä", answer);
    }

    @Test
    void r6_a_stream_route_hands_the_body_stream_untouched_and_unread_to_the_function_with_no_cap() {
        AtomicReference<InputStream> received = new AtomicReference<>();
        CountingInputStream body = new CountingInputStream(3L * ONE_MEGABYTE);
        long[] readBeforeTheFunction = new long[1];
        InMemoryServer server = serve(configuration(new Notes())
                .limitingMappedBodiesTo(10)
                .put("/upload").allowedFor(anyone()).takingStream().returning(Long.class)
                .calling(Notes.class, (notes, call) -> {
                    readBeforeTheFunction[0] = body.bytesRead();
                    received.set(call.body());
                    return call.body().transferTo(OutputStream.nullOutputStream());
                }));

        ReceivedAnswer answer = server.send(TestRequest.put("/upload").withBodyStream(() -> body));

        assertEquals(String.valueOf(3L * ONE_MEGABYTE), answer.bodyText());
        assertSame(body, received.get());
        assertEquals(0, readBeforeTheFunction[0]);
    }

    @Test
    void r6_a_stream_route_passes_512_megabytes_that_exist_only_as_a_counter_never_as_a_buffer() {
        long fiveHundredTwelveMegabytes = 512L * ONE_MEGABYTE;
        InMemoryServer server = serve(configuration(new Notes())
                .put("/upload").allowedFor(anyone()).takingStream().returning(Long.class)
                .calling(Notes.class, (notes, call) -> call.body().transferTo(OutputStream.nullOutputStream())));

        ReceivedAnswer answer = server.send(TestRequest.put("/upload")
                .withBodyStream(() -> new CountingInputStream(fiveHundredTwelveMegabytes)));

        assertEquals(String.valueOf(fiveHundredTwelveMegabytes), answer.bodyText());
    }

    @Test
    void r6_a_route_without_body_reads_none() {
        CountingInputStream body = new CountingInputStream(100);
        InMemoryServer server = serve(configuration(new Notes())
                .post("/count").allowedFor(anyone()).returning(Integer.class)
                        .calling(Notes.class, (n, c) -> n.count()));

        assertEquals("0", server.send(TestRequest.post("/count").withBodyStream(() -> body)).bodyText());
        assertEquals(0, body.bytesRead());
    }

    @Test
    void r6_an_unauthorised_upload_is_refused_before_any_of_its_body_is_read() {
        CountingInputStream body = new CountingInputStream(10L * ONE_MEGABYTE);
        InMemoryServer server = serve(configuration(new Notes())
                .put("/upload").allowedFor(admins()).takingStream().returning(Long.class)
                .calling(Notes.class, (notes, call) -> call.body().transferTo(OutputStream.nullOutputStream())));

        assertEquals(401, server.send(TestRequest.put("/upload").withBodyStream(() -> body)).status());
        assertEquals(0, body.bytesRead());
    }

    private static InMemoryServer notesByKey(boolean countOpenToAnyone) {
        return serve(configuration(new Notes())
                .convertingBodiesWith(new ToyConversions().reading(RpcMessage.class, RpcMessage::parse))
                .post("/rpc").routedByKey(RpcMessage.class, RpcMessage::function)
                .forKey("notes.add").allowedFor(agents()).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> notes.add(call.body().argument()))
                .forKey("notes.count").allowedFor(countOpenToAnyone ? anyone() : admins()).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> notes.count())
                .endOfAddress());
    }

    @Test
    void r6_an_unidentified_caller_to_a_keyed_address_without_open_keys_gets_401_before_its_body_is_read() {
        InMemoryServer server = notesByKey(false);

        ReceivedAnswer answer = server.send(TestRequest.post("/rpc").withBodyStream(BodyThatMustNotBeRead::new));

        assertEquals(401, answer.status());
    }

    @Test
    void r6_a_keyed_address_with_a_key_open_to_anyone_reads_the_body_first_and_checks_each_keys_rule() {
        InMemoryServer server = notesByKey(true);

        ReceivedAnswer openKey = server.send(TestRequest.post("/rpc").withBody("notes.count\n"));
        ReceivedAnswer closedKeyByNobody = server.send(TestRequest.post("/rpc").withBody("notes.add\nmilk"));
        ReceivedAnswer closedKeyByAgent = server.send(TestRequest.post("/rpc")
                .withHeader("Authorization", bearer(AGENT_TOKEN)).withBody("notes.add\nmilk"));

        assertEquals("0", openKey.bodyText());
        assertEquals(401, closedKeyByNobody.status());
        assertEquals("1", closedKeyByAgent.bodyText());
    }
}
