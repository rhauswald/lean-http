package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.ConfigurationRefused;
import org.junit.jupiter.api.Test;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Caller.admins;
import static io.github.rhauswald.leanhttp.inmemory.Caller.agents;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.ADMIN_TOKEN;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.AGENT_TOKEN;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.bearer;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R1RoutingTest {

    @Test
    void r1_a_method_and_template_route_hands_its_named_parts_to_the_function() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/orders/<order>/lines/<line>").allowedFor(anyone()).returning(String.class)
                .calling(Notes.class, (notes, call) -> call.pathPart("order") + "/" + call.pathPart("line")));

        ReceivedAnswer answer = server.send(TestRequest.get("/orders/a%20b/lines/7"));

        assertEquals(200, answer.status());
        assertEquals("a b/7", answer.bodyText());
    }

    @Test
    void r1_a_wildcard_matches_any_deeper_path_and_hands_on_the_rest() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/files/*").allowedFor(anyone()).returning(String.class)
                .calling(Notes.class, (notes, call) -> call.pathPart("*")));

        assertEquals("a/b/c.txt", server.send(TestRequest.get("/files/a/b/c.txt")).bodyText());
        assertEquals("one", server.send(TestRequest.get("/files/one")).bodyText());
        assertEquals(404, server.send(TestRequest.get("/files")).status());
    }

    @Test
    void r1_a_path_that_matches_a_template_but_not_its_method_gets_the_not_found_answer() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/notes").allowedFor(anyone()).returning(String.class)
                        .calling(Notes.class, (notes, call) -> "ok"));

        assertEquals(404, server.send(TestRequest.delete("/notes")).status());
        assertEquals(404, server.send(TestRequest.get("/notes/")).status());
        assertEquals(404, server.send(TestRequest.get("/other")).status());
    }

    @Test
    void r1_the_first_registered_route_that_matches_wins() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/notes/new").allowedFor(anyone()).returning(String.class)
                        .calling(Notes.class, (notes, call) -> "fixed")
                .get("/notes/<id>").allowedFor(anyone()).returning(String.class)
                        .calling(Notes.class, (notes, call) -> "named")
                .get("/notes/*").allowedFor(anyone()).returning(String.class)
                        .calling(Notes.class, (notes, call) -> "rest"));

        assertEquals("fixed", server.send(TestRequest.get("/notes/new")).bodyText());
        assertEquals("named", server.send(TestRequest.get("/notes/12")).bodyText());
        assertEquals("rest", server.send(TestRequest.get("/notes/12/history")).bodyText());
    }

    @Test
    void r1_a_custom_condition_narrows_a_route_and_the_next_route_takes_what_it_leaves() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/notes").when("version 2 is asked for", request -> request.header("X-Version").equals(
                        java.util.Optional.of("2")))
                .allowedFor(anyone()).returning(String.class).calling(Notes.class, (notes, call) -> "version 2")
                .get("/notes").allowedFor(anyone()).returning(String.class)
                        .calling(Notes.class, (notes, call) -> "version 1"));

        assertEquals("version 2", server.send(TestRequest.get("/notes").withHeader("X-Version", "2")).bodyText());
        assertEquals("version 1", server.send(TestRequest.get("/notes")).bodyText());
    }

    @Test
    void r1_a_route_can_have_a_condition_of_its_own_on_any_method_and_path() {
        InMemoryServer server = serve(configuration(new Notes())
                .routeWhen("the sender is on loopback", request -> request.sender().getAddress().isLoopbackAddress())
                .allowedFor(anyone()).returning(String.class).calling(Notes.class, (notes, call) -> "local"));

        assertEquals("local", server.send(TestRequest.patch("/anything/at/all")).bodyText());
    }

    @Test
    void r1_functions_behind_one_address_are_routed_by_a_key_in_the_parsed_body_each_with_its_own_rule() {
        Notes notes = new Notes();
        InMemoryServer server = serve(configuration(notes)
                .convertingBodiesWith(new ToyConversions().reading(RpcMessage.class, RpcMessage::parse))
                .post("/rpc").routedByKey(RpcMessage.class, RpcMessage::function)
                .forKey("notes.add").allowedFor(agents()).returning(Integer.class)
                .calling(Notes.class, (theNotes, call) -> theNotes.add(call.body().argument()))
                .forKey("notes.count").allowedFor(admins()).returning(Integer.class)
                .calling(Notes.class, (theNotes, call) -> theNotes.count())
                .endOfAddress());
        int parsedBefore = RpcMessage.PARSED.get();

        ReceivedAnswer added = server.send(TestRequest.post("/rpc").withHeader("Authorization", bearer(AGENT_TOKEN))
                .withBody("notes.add\nbuy milk"));
        ReceivedAnswer countByAgent = server.send(TestRequest.post("/rpc")
                .withHeader("Authorization", bearer(AGENT_TOKEN)).withBody("notes.count\n"));
        ReceivedAnswer countByAdmin = server.send(TestRequest.post("/rpc")
                .withHeader("Authorization", bearer(ADMIN_TOKEN)).withBody("notes.count\n"));
        ReceivedAnswer unknownKey = server.send(TestRequest.post("/rpc")
                .withHeader("Authorization", bearer(ADMIN_TOKEN)).withBody("notes.delete\n"));

        assertEquals("1", added.bodyText());
        assertEquals(403, countByAgent.status());
        assertEquals("1", countByAdmin.bodyText());
        assertEquals(404, unknownKey.status());
        assertEquals(4, RpcMessage.PARSED.get() - parsedBefore, "each body is parsed exactly once");
    }

    @Test
    void r1_a_body_routed_by_key_that_cannot_be_parsed_gets_400() {
        InMemoryServer server = serve(configuration(new Notes())
                .convertingBodiesWith(new ToyConversions().reading(RpcMessage.class, RpcMessage::parse))
                .post("/rpc").routedByKey(RpcMessage.class, RpcMessage::function)
                .forKey("ping").allowedFor(anyone()).returning(String.class)
                        .calling(Notes.class, (notes, call) -> "pong")
                .endOfAddress());

        assertEquals(400, server.send(TestRequest.post("/rpc").withBody("no newline")).status());
        assertEquals("pong", server.send(TestRequest.post("/rpc").withBody("ping\n")).bodyText());
    }

    @Test
    void r1_two_routes_with_the_same_method_and_template_are_refused_when_built() {
        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, () -> configuration(new Notes())
                .get("/notes/<id>").allowedFor(anyone()).returning(String.class)
                        .calling(Notes.class, (notes, call) -> "a")
                .get("/notes/<number>").allowedFor(admins()).returning(String.class)
                        .calling(Notes.class, (notes, c) -> "b")
                .build());

        assertTrue(refused.getMessage().contains("GET /notes/<number>"), refused.getMessage());
    }

    @Test
    void r1_the_same_key_twice_under_one_address_is_refused_when_built() {
        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, () -> configuration(new Notes())
                .convertingBodiesWith(new ToyConversions().reading(RpcMessage.class, RpcMessage::parse))
                .post("/rpc").routedByKey(RpcMessage.class, RpcMessage::function)
                .forKey("ping").allowedFor(anyone()).returning(String.class).calling(Notes.class, (notes, call) -> "a")
                .forKey("ping").allowedFor(anyone()).returning(String.class).calling(Notes.class, (notes, call) -> "b")
                .endOfAddress()
                .build());

        assertTrue(refused.getMessage().contains("POST /rpc key ping is registered twice"), refused.getMessage());
    }
}
