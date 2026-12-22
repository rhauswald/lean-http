package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.ConfigurationRefused;
import io.github.rhauswald.leanhttp.LeanHttp;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static io.github.rhauswald.leanhttp.inmemory.Caller.admins;
import static io.github.rhauswald.leanhttp.inmemory.Fixtures.configuration;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class R12ChecksWhenBuiltTest {

    record Order(String number) {
    }

    record NewOrder(String item) {
    }

    @Test
    void r12_a_route_without_rule_is_refused_naming_the_route() {
        var configuration = configuration(new Notes());
        configuration.post("/orders");
        configuration.convertingBodiesWith(new ToyConversions().reading(RpcMessage.class, RpcMessage::parse))
                .post("/rpc").routedByKey(RpcMessage.class, RpcMessage::function).forKey("ping");

        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, configuration::build);

        assertEquals(List.of(
                "Route POST /orders has no rule (say allowedFor(...), even for anyone())",
                "Route POST /rpc key ping has no rule (say allowedFor(...), even for anyone())"), refused.problems());
    }

    @Test
    void r12_two_routes_with_the_same_condition_are_refused_naming_the_second() {
        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, () -> configuration(new Notes())
                .get("/orders/<id>").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 1)
                .get("/orders/<number>").allowedFor(admins()).returning(Integer.class).calling(Notes.class, (n, c) -> 2)
                .build());

        assertEquals(List.of("Route GET /orders/<number> has the same condition as an earlier route"),
                refused.problems());
    }

    @Test
    void r12_a_function_of_a_feature_nobody_answers_for_is_refused_naming_the_route() {
        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, () -> configuration()
                .get("/notes").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> n.count())
                .build());

        assertEquals(List.of("Route GET /notes calls " + Notes.class.getName()
                + ", but no feature provider provides it"), refused.problems());
    }

    @Test
    void r12_a_mapped_route_without_conversion_for_its_argument_or_result_is_refused_naming_the_route() {
        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, () -> LeanHttp
                .forCallersOfType(Caller.class)
                .withFeatures(new Notes())
                .convertingBodiesWith(ToyConversions.forTextAndNumbers())
                .convertingResultsWith(ToyConversions.forTextAndNumbers())
                .post("/orders").allowedFor(anyone()).taking(NewOrder.class).returning(Integer.class)
                .calling(Notes.class, (notes, call) -> 1)
                .get("/orders/<id>").allowedFor(anyone()).returning(Order.class)
                .calling(Notes.class, (notes, call) -> new Order(call.pathPart("id")))
                .build());

        assertEquals(List.of(
                "Route POST /orders takes " + NewOrder.class.getName() + ", but no body conversion can produce it",
                "Route GET /orders/<id> returns " + Order.class.getName()
                        + ", but no result conversion can turn it into a body"), refused.problems());
    }

    @Test
    void r12_a_route_with_a_rule_but_nothing_that_answers_it_is_refused() {
        var configuration = configuration(new Notes());
        configuration.get("/half").allowedFor(anyone()).returning(Integer.class);

        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, configuration::build);

        assertEquals(List.of("Route GET /half has no function or handler that answers it"), refused.problems());
    }

    @Test
    void r12_every_problem_is_reported_at_once() {
        var configuration = configuration();
        configuration.get("/a");
        configuration.get("/b").allowedFor(anyone()).returning(Integer.class).calling(Notes.class, (n, c) -> 1);

        ConfigurationRefused refused = assertThrows(ConfigurationRefused.class, configuration::build);

        assertEquals(2, refused.problems().size());
    }
}
