package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.access.Rule;

import java.util.Optional;

/** One route, or one key of an address, as registered so far. Fields stay null until the registration sets them. */
final class EndpointDraft<I> {
    enum BodyMode { NONE, MAPPED, STREAM, PARSED_MESSAGE }

    enum ResultMode { NONE, CONVERTED, STREAM }

    final String route;
    final Optional<String> key;
    Rule<I> rule;
    Headers answerHeaders = Headers.none();
    BodyMode bodyMode = BodyMode.NONE;
    Class<?> argumentType;
    BodyToArgument bodyConversion;
    ResultMode resultMode = ResultMode.NONE;
    Class<?> resultType;
    ResultToBody resultConversion;
    Class<?> featureType;
    FeatureFunction<Object, Object, I, Object> function;
    FeatureProcedure<Object, Object, I> procedure;
    LowLevelHandler<I> handler;

    EndpointDraft(String route, Optional<String> key) {
        this.route = route;
        this.key = key;
    }

    String name() {
        return key.map(theKey -> route + " key " + theKey).orElse(route);
    }

    boolean isAnswered() {
        return function != null || procedure != null || handler != null;
    }
}
