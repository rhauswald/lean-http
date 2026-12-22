package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.access.Authenticator;
import io.github.rhauswald.leanhttp.access.Authenticators;
import io.github.rhauswald.leanhttp.access.Identification;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.rhauswald.leanhttp.access.Rule.anyIdentifiedCaller;
import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Caller.admins;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R3AuthenticationTest {

    /** A caller identified by a one-time link: the holder of the link may fetch one document. */
    record LinkHolder(String document) implements Caller {
    }

    static final class TooManyWrongTries extends Exception {
        TooManyWrongTries() {
            super("too many wrong tries");
        }
    }

    private static Configuration<Caller> whoIsAskingConfiguration() {
        return LeanHttp.forCallersOfType(Caller.class)
                .withFeatures(new Notes())
                .convertingResultsWith(ToyConversions.forTextAndNumbers())
                .reportingFailuresTo(failure -> {
                })
                .get("/whoami").allowedFor(anyIdentifiedCaller()).returning(String.class)
                .calling(Notes.class, (notes, call) -> call.caller().orElseThrow().toString())
                .get("/admin/whoami").allowedFor(anyIdentifiedCaller()).returning(String.class)
                .calling(Notes.class, (notes, call) -> call.caller().orElseThrow().toString())
                .get("/links/<link>").allowedFor(anyIdentifiedCaller()).returning(String.class)
                .calling(Notes.class, (notes, call) -> call.caller().orElseThrow().toString());
    }

    @Test
    void r3_convenience_authenticators_read_a_header_a_bearer_token_a_path_part_or_a_query_parameter() {
        InMemoryServer server = serve(whoIsAskingConfiguration()
                .identifyingCallersWith(Authenticators.byHeader("X-Agent-Key",
                        key -> key.equals("k1") ? Optional.of(new Caller.Agent("by-header")) : Optional.empty()))
                .identifyingCallersWith(Authenticators.byBearerToken(
                        token -> token.equals("t1") ? Optional.of(new Caller.Admin("by-bearer")) : Optional.empty()))
                .identifyingCallersWith(Authenticators.byPathPart("link",
                        link -> Optional.of(new LinkHolder("document-of-" + link))))
                .identifyingCallersWith(Authenticators.byQueryParameter("key",
                        key -> Optional.of(new Caller.Agent("by-query-" + key)))));

        assertEquals("Agent[name=by-header]",
                server.send(TestRequest.get("/whoami").withHeader("X-Agent-Key", "k1")).bodyText());
        assertEquals("Admin[name=by-bearer]",
                server.send(TestRequest.get("/whoami").withHeader("Authorization", "bearer t1")).bodyText());
        assertEquals("LinkHolder[document=document-of-abc]",
                server.send(TestRequest.get("/links/abc")).bodyText());
        assertEquals("Agent[name=by-query-q]", server.send(TestRequest.get("/whoami?key=q")).bodyText());
        assertEquals(401, server.send(TestRequest.get("/whoami").withHeader("X-Agent-Key", "wrong")).status());
    }

    @Test
    void r3_an_authenticator_limited_to_some_routes_is_not_asked_elsewhere() {
        AtomicInteger adminAuthenticatorAsked = new AtomicInteger();
        Authenticator<Caller> adminLogin = request -> {
            adminAuthenticatorAsked.incrementAndGet();
            return request.header("X-Login").<Identification<Caller>>map(
                    login -> Identification.identified(new Caller.Admin(login))).orElse(Identification.notIdentified());
        };
        InMemoryServer server = serve(whoIsAskingConfiguration()
                .identifyingCallersWith(adminLogin.onlyUnderPath("/admin"))
                .identifyingCallersWith(Authenticators.<Caller>byHeader("X-Agent-Key",
                        key -> Optional.of(new Caller.Agent(key))).onlyWhen(request -> !request.path().startsWith(
                                "/admin"))));

        assertEquals("Admin[name=ada]",
                server.send(TestRequest.get("/admin/whoami").withHeader("X-Login", "ada")).bodyText());
        assertEquals(401, server.send(TestRequest.get("/admin/whoami").withHeader("X-Agent-Key", "bot")).status());
        assertEquals(401, server.send(TestRequest.get("/whoami").withHeader("X-Login", "ada")).status());
        assertEquals("Agent[name=bot]",
                server.send(TestRequest.get("/whoami").withHeader("X-Agent-Key", "bot")).bodyText());
        assertEquals(2, adminAuthenticatorAsked.get());
    }

    @Test
    void r3_an_authenticator_adds_a_renewed_token_to_the_answer_together_with_the_identity() {
        InMemoryServer server = serve(whoIsAskingConfiguration()
                .get("/admin-only").allowedFor(admins()).returning(String.class).calling(Notes.class, (n, c) -> "ok")
                .identifyingCallersWith(request -> request.header("X-Token")
                        .<Identification<Caller>>map(token -> Identification.<Caller>identified(new Caller.Agent(token))
                                .addingToAnswer("X-Renewed-Token", token + "-renewed"))
                        .orElse(Identification.notIdentified())));

        ReceivedAnswer allowed = server.send(TestRequest.get("/whoami").withHeader("X-Token", "abc"));
        ReceivedAnswer refused = server.send(TestRequest.get("/admin-only").withHeader("X-Token", "abc"));

        assertEquals("abc-renewed", allowed.header("X-Renewed-Token").orElseThrow());
        assertEquals(403, refused.status());
        assertEquals("abc-renewed", refused.header("X-Renewed-Token").orElseThrow());
    }

    @Test
    void r3_an_authenticator_refuses_with_its_own_failure_which_is_mapped_like_any_exception() {
        InMemoryServer server = serve(whoIsAskingConfiguration()
                .identifyingCallersWith(request -> {
                    throw new TooManyWrongTries();
                })
                .mapping(TooManyWrongTries.class, (exception, request) -> Answer.status(429)
                        .withText("text/plain", exception.getMessage())));

        ReceivedAnswer answer = server.send(TestRequest.get("/whoami"));

        assertEquals(429, answer.status());
        assertEquals("too many wrong tries", answer.bodyText());
    }

    @Test
    void r3_authenticators_are_asked_in_order_and_the_first_identity_wins_and_open_routes_ask_none() {
        AtomicInteger asked = new AtomicInteger();
        InMemoryServer server = serve(whoIsAskingConfiguration()
                .get("/open").allowedFor(anyone()).returning(String.class)
                .calling(Notes.class, (notes, call) -> "caller present: " + call.caller().isPresent())
                .identifyingCallersWith(request -> {
                    asked.incrementAndGet();
                    return Identification.identified(new Caller.Agent("first"));
                })
                .identifyingCallersWith(request -> {
                    throw new AssertionError("never asked after an identity was found");
                }));

        assertEquals("Agent[name=first]", server.send(TestRequest.get("/whoami")).bodyText());
        assertEquals("caller present: false", server.send(TestRequest.get("/open")).bodyText());
        assertEquals(1, asked.get());
    }

    @Test
    void r3_the_framework_checks_nothing_itself_an_unknown_token_simply_identifies_nobody() {
        InMemoryServer server = serve(whoIsAskingConfiguration()
                .identifyingCallersWith(Authenticators.byBearerToken(token -> Optional.empty())));

        ReceivedAnswer answer = server.send(TestRequest.get("/whoami").withHeader("Authorization", "Bearer x"));

        assertEquals(401, answer.status());
        assertTrue(answer.header("Set-Cookie").isEmpty());
    }

    private static InMemoryServer serve(Configuration<Caller> configuration) {
        return InMemoryServer.serving(configuration.build());
    }
}
