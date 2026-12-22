package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.BodyNotUnderstood;
import io.github.rhauswald.leanhttp.BodyToArgument;
import io.github.rhauswald.leanhttp.FeatureProvider;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.ResultToBody;
import io.github.rhauswald.leanhttp.TextBody;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.serve;
import static org.junit.jupiter.api.Assertions.assertEquals;

class R10ExtensionPointsTest {

    /** A feature the application creates per call; the framework could not construct it. */
    static final class RequestCounter {
        private static int created;
        private final int number;

        private RequestCounter() {
            number = ++created;
        }

        int number() {
            return number;
        }
    }

    @Test
    void r10a_the_feature_provider_is_asked_for_the_features_type_on_every_call() {
        List<Class<?>> asked = new ArrayList<>();
        FeatureProvider freshCounters = new FeatureProvider() {
            @Override
            public boolean provides(Class<?> featureType) {
                return featureType == RequestCounter.class;
            }

            @Override
            public <F> F provide(Class<F> featureType) {
                asked.add(featureType);
                return featureType.cast(new RequestCounter());
            }
        };
        InMemoryServer server = serve(configuration()
                .withFeatureProvider(freshCounters)
                .get("/number").allowedFor(anyone()).returning(Integer.class)
                .calling(RequestCounter.class, (counter, call) -> counter.number()));

        int first = Integer.parseInt(server.send(TestRequest.get("/number")).bodyText());
        int second = Integer.parseInt(server.send(TestRequest.get("/number")).bodyText());

        assertEquals(first + 1, second);
        assertEquals(List.of(RequestCounter.class, RequestCounter.class), asked);
    }

    @Test
    void r10a_the_first_provider_that_provides_a_type_answers_for_it() {
        Notes first = new Notes();
        first.add("in the first");
        InMemoryServer server = serve(configuration(first)
                .withFeatures(new Notes())
                .get("/count").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> n.count()));

        assertEquals("1", server.send(TestRequest.get("/count")).bodyText());
    }

    @Test
    void r10b_body_to_argument_gets_the_text_the_content_type_and_the_wanted_type() {
        List<String> seen = new ArrayList<>();
        BodyToArgument recording = new BodyToArgument() {
            @Override
            public boolean canConvertTo(Class<?> argumentType) {
                return argumentType == StringBuilder.class;
            }

            @Override
            public <A> A convertBody(String bodyText, Optional<String> contentType, Class<A> argumentType) {
                seen.add(bodyText + "|" + contentType.orElse("-") + "|" + argumentType.getSimpleName());
                return argumentType.cast(new StringBuilder(bodyText));
            }
        };
        InMemoryServer server = serve(configuration(new Notes())
                .convertingBodiesWith(recording)
                .post("/reverse").allowedFor(anyone()).taking(StringBuilder.class).returning(String.class)
                .calling(Notes.class, (notes, call) -> call.body().reverse().toString()));

        String answer = server.send(TestRequest.post("/reverse").withHeader("Content-Type", "text/x-toy")
                .withBody("abc")).bodyText();

        assertEquals("cba", answer);
        assertEquals(List.of("abc|text/x-toy|StringBuilder"), seen);
    }

    @Test
    void r10c_result_to_body_produces_body_text_and_content_type() {
        ResultToBody bracketed = new ResultToBody() {
            @Override
            public boolean canConvertFrom(Class<?> resultType) {
                return resultType == Integer.class;
            }

            @Override
            public TextBody convertResult(Object result) {
                return new TextBody("text/x-bracketed", "[" + result + "]");
            }
        };
        InMemoryServer server = InMemoryServer.serving(LeanHttp.forCallersOfType(Caller.class)
                .withFeatures(new Notes())
                .convertingResultsWith(bracketed)
                .get("/count").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 4)
                .build());

        ReceivedAnswer answer = server.send(TestRequest.get("/count"));

        assertEquals("[4]", answer.bodyText());
        assertEquals("text/x-bracketed", answer.header("Content-Type").orElseThrow());
    }

    @Test
    void r10_a_route_overrides_both_conversions_for_itself_while_the_others_keep_the_configured_ones() {
        BodyToArgument legacyNumbers = new BodyToArgument() {
            @Override
            public boolean canConvertTo(Class<?> argumentType) {
                return argumentType == Integer.class;
            }

            @Override
            public <A> A convertBody(String bodyText, Optional<String> contentType, Class<A> argumentType)
                    throws BodyNotUnderstood {
                if (!bodyText.startsWith("n:")) {
                    throw new BodyNotUnderstood("not a legacy number");
                }
                return argumentType.cast(Integer.valueOf(bodyText.substring(2)));
            }
        };
        ResultToBody legacyText = new ResultToBody() {
            @Override
            public boolean canConvertFrom(Class<?> resultType) {
                return resultType == Integer.class;
            }

            @Override
            public TextBody convertResult(Object result) {
                return new TextBody("text/x-legacy", "n:" + result);
            }
        };
        InMemoryServer server = serve(configuration(new Notes())
                .post("/legacy/double").allowedFor(anyone()).taking(Integer.class, legacyNumbers)
                .returning(Integer.class, legacyText).calling(Notes.class, (notes, call) -> call.body() * 2)
                .post("/double").allowedFor(anyone()).taking(Integer.class).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> call.body() * 2));

        assertEquals("n:8", server.send(TestRequest.post("/legacy/double").withBody("n:4")).bodyText());
        assertEquals("8", server.send(TestRequest.post("/double").withBody("4")).bodyText());
        assertEquals(400, server.send(TestRequest.post("/legacy/double").withBody("4")).status());
    }
}
