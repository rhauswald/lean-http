package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.internal.PathTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/** A checked route: its condition and where it leads. */
record Route<I>(Optional<String> method,
                Optional<PathTemplate> template,
                List<Predicate<Request>> conditions,
                Destination<I> destination) {

    sealed interface Destination<I> {
    }

    record Single<I>(Endpoint<I> endpoint) implements Destination<I> {
    }

    record ByKey<I>(String route,
                    Class<?> messageType,
                    BodyToArgument conversion,
                    KeyOfMessage<Object> keyOf,
                    Map<String, Endpoint<I>> endpointsByKey) implements Destination<I> {

        boolean anyKeyOpenToAnyone() {
            return endpointsByKey.values().stream().anyMatch(endpoint -> endpoint.rule().isOpenToAnyone());
        }
    }

    /** The request with its named path parts, if this route's condition holds. */
    Optional<Request> match(Request request, List<String> decodedSegments) {
        if (method.isPresent() && !method.get().equals(request.method())) {
            return Optional.empty();
        }
        Optional<Request> matched = template.isEmpty()
                ? Optional.of(request)
                : template.get().match(decodedSegments).map(request::withPathParts);
        return matched.filter(withParts -> conditions.stream().allMatch(condition -> condition.test(withParts)));
    }
}
