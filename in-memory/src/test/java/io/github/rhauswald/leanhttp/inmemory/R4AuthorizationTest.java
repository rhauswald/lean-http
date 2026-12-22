package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.ConfigurationRefused;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.access.Identification;
import io.github.rhauswald.leanhttp.access.CallerNotAllowed;
import io.github.rhauswald.leanhttp.access.CallerNotIdentified;
import io.github.rhauswald.leanhttp.access.Rule;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static io.github.rhauswald.leanhttp.access.Rule.anyIdentifiedCaller;
import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.access.Rule.callersWhere;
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

class R4AuthorizationTest {

    private static TestRequest getAs(String path, String token) {
        return TestRequest.get(path).withHeader("Authorization", bearer(token));
    }

    @Test
    void r4_a_route_that_never_states_its_rule_cannot_be_built() {
        var configuration = configuration(new Notes());
        configuration.get("/forgotten");

        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, configuration::build);

        assertTrue(refused.getMessage().contains("Route GET /forgotten has no rule"), refused.getMessage());
    }

    @Test
    void r4_anyone_any_identified_caller_and_predicates_over_the_identity_are_rules() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/public").allowedFor(anyone()).returning(String.class).calling(Notes.class, (n, c) -> "public")
                .get("/members").allowedFor(anyIdentifiedCaller()).returning(String.class)
                .calling(Notes.class, (n, c) -> "members")
                .get("/admin").allowedFor(admins()).returning(String.class).calling(Notes.class, (n, c) -> "admin")
                .get("/staff").allowedFor(admins().or(agents())).returning(String.class)
                .calling(Notes.class, (n, c) -> "staff"));

        assertEquals(200, server.send(TestRequest.get("/public")).status());
        assertEquals(401, server.send(TestRequest.get("/members")).status());
        assertEquals(200, server.send(getAs("/members", AGENT_TOKEN)).status());
        assertEquals(403, server.send(getAs("/admin", AGENT_TOKEN)).status());
        assertEquals(200, server.send(getAs("/admin", ADMIN_TOKEN)).status());
        assertEquals(200, server.send(getAs("/staff", AGENT_TOKEN)).status());
        assertEquals(401, server.send(TestRequest.get("/staff")).status());
    }

    @Test
    void r4_a_rule_may_look_at_the_request_too() {
        Rule<Caller> adminsFromLoopback = callersWhere((caller, request) -> caller instanceof Caller.Admin
                && request.sender().getAddress().isLoopbackAddress());
        InMemoryServer server = serve(configuration(new Notes())
                .get("/maintenance").allowedFor(adminsFromLoopback).returning(String.class)
                .calling(Notes.class, (n, c) -> "ok"));

        assertEquals(200, server.send(getAs("/maintenance", ADMIN_TOKEN)).status());
        assertEquals(403, server.send(getAs("/maintenance", ADMIN_TOKEN)
                .from(new java.net.InetSocketAddress("192.0.2.7", 4000))).status());
    }

    @Test
    void r4_the_rule_is_checked_before_the_function_is_called() {
        AtomicInteger calls = new AtomicInteger();
        InMemoryServer server = serve(configuration(new Notes())
                .get("/admin").allowedFor(admins()).returning(Integer.class)
                .calling(Notes.class, (n, c) -> calls.incrementAndGet()));

        server.send(getAs("/admin", AGENT_TOKEN));
        server.send(TestRequest.get("/admin"));

        assertEquals(0, calls.get());
    }

    @Test
    void r4_permissions_on_data_are_the_features_business_it_gets_the_identity_and_may_refuse() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/documents/<owner>").allowedFor(anyIdentifiedCaller()).returning(String.class)
                .calling(Notes.class, (notes, call) -> {
                    Caller caller = call.caller().orElseThrow();
                    if (!(caller instanceof Caller.Agent(String name) && name.equals(call.pathPart("owner")))) {
                        throw new CallerNotAllowed("not the owner");
                    }
                    return "the document of " + call.pathPart("owner");
                }));

        assertEquals("the document of bot", server.send(getAs("/documents/bot", AGENT_TOKEN)).bodyText());
        assertEquals(403, server.send(getAs("/documents/ada", AGENT_TOKEN)).status());
    }

    @Test
    void r4_the_refusal_answers_401_and_403_are_answered_in_one_place_and_replaceable() {
        InMemoryServer server = serve(configuration(new Notes())
                .get("/admin").allowedFor(admins()).returning(String.class).calling(Notes.class, (n, c) -> "admin")
                .mapping(CallerNotIdentified.class, (exception, request) -> Answer.status(401)
                        .withHeader("WWW-Authenticate", "Bearer"))
                .mapping(CallerNotAllowed.class, (exception, request) -> Answer.status(404)));

        ReceivedAnswer nobody = server.send(TestRequest.get("/admin"));
        ReceivedAnswer agent = server.send(getAs("/admin", AGENT_TOKEN));

        assertEquals("Bearer", nobody.header("WWW-Authenticate").orElseThrow());
        assertEquals(404, agent.status());
    }

    @Test
    void r4_on_a_keyed_address_without_open_keys_the_caller_is_identified_once_and_each_key_keeps_its_rule() {
        AtomicInteger authenticatorAsked = new AtomicInteger();
        ToyConversions conversions = ToyConversions.forTextAndNumbers().reading(RpcMessage.class, RpcMessage::parse);
        InMemoryServer server = InMemoryServer.serving(LeanHttp.forCallersOfType(Caller.class)
                .withFeatures(new Notes())
                .convertingBodiesWith(conversions)
                .convertingResultsWith(conversions)
                .identifyingCallersWith(request -> {
                    authenticatorAsked.incrementAndGet();
                    return request.header("X-Role").<Identification<Caller>>map(role -> Identification.identified(
                            role.equals("admin") ? new Caller.Admin("ada") : new Caller.Agent("bot")))
                            .orElse(Identification.notIdentified());
                })
                .post("/rpc").routedByKey(RpcMessage.class, RpcMessage::function)
                .forKey("notes.count").allowedFor(admins()).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> notes.count())
                .endOfAddress()
                .build());

        ReceivedAnswer agent = server.send(TestRequest.post("/rpc").withHeader("X-Role", "agent")
                .withBody("notes.count\n"));
        ReceivedAnswer admin = server.send(TestRequest.post("/rpc").withHeader("X-Role", "admin")
                .withBody("notes.count\n"));

        assertEquals(403, agent.status());
        assertEquals("0", admin.bodyText());
        assertEquals(2, authenticatorAsked.get(), "asked once per request, not again for the key's rule");
    }
}
