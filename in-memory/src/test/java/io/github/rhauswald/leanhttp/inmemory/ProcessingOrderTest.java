package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.BodyToArgument;
import io.github.rhauswald.leanhttp.CallObserver;
import io.github.rhauswald.leanhttp.CallRecord;
import io.github.rhauswald.leanhttp.CallStart;
import io.github.rhauswald.leanhttp.access.Identification;
import io.github.rhauswald.leanhttp.access.Rule;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Section 2 of the requirements: the one way a request is processed, step by step. */
class ProcessingOrderTest {

    @Test
    void section2_checks_route_who_asks_rule_body_hooks_call_answer_happen_in_this_order() {
        List<String> steps = new ArrayList<>();
        BodyToArgument recordingBodies = new BodyToArgument() {
            @Override
            public boolean canConvertTo(Class<?> argumentType) {
                return argumentType == String.class;
            }

            @Override
            public <A> A convertBody(String bodyText, Optional<String> contentType, Class<A> argumentType) {
                steps.add("read body");
                return argumentType.cast(bodyText);
            }
        };
        Rule<Caller> recordingRule = Rule.callersWhere((caller, request) -> steps.add("check rule"));
        InMemoryServer server = serve(configuration(new Notes())
                .checkingBeforeRouting(request -> {
                    steps.add("check before routing");
                    return Optional.empty();
                })
                .identifyingCallersWith(request -> {
                    steps.add("find out who asks on " + request.pathPart("id").orElse("no route yet"));
                    return Identification.identified(new Caller.Agent("bot"));
                })
                .observingCallsWith(new CallObserver<>() {
                    @Override
                    public void beforeCall(CallStart<Caller> start) {
                        steps.add("before call");
                    }

                    @Override
                    public void afterCall(CallRecord<Caller> record) {
                        steps.add("after call");
                    }
                })
                .post("/notes/<id>").allowedFor(recordingRule).taking(String.class, recordingBodies)
                .returning(String.class).calling(Notes.class, (notes, call) -> {
                    steps.add("call");
                    return "answer";
                }));

        String answer = server.send(TestRequest.post("/notes/7").withBody("text")).bodyText();

        assertEquals("answer", answer);
        assertEquals(List.of("check before routing", "find out who asks on 7", "check rule", "read body",
                "before call", "call", "after call"), steps);
    }
}
