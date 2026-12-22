package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.internal.CappedBodyReading;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Turns a configuration into processing, or refuses it with every problem found (R12). */
final class ConfigurationCheck<I> {
    private final Configuration<I> configuration;
    private final List<String> problems = new ArrayList<>();

    private ConfigurationCheck(Configuration<I> configuration) {
        this.configuration = configuration;
    }

    static <I> Processing<I> checkedProcessing(Configuration<I> configuration) {
        ConfigurationCheck<I> check = new ConfigurationCheck<>(configuration);
        List<Route<I>> routes = check.routes();
        if (!check.problems.isEmpty()) {
            throw new ConfigurationRefused(check.problems);
        }
        return new Processing<>(configuration, routes);
    }

    private List<Route<I>> routes() {
        List<Route<I>> routes = new ArrayList<>();
        Set<String> shapes = new HashSet<>();
        for (RouteDraft<I> draft : configuration.routes) {
            draft.plainShape().filter(shape -> !shapes.add(shape)).ifPresent(shape -> problems.add(
                    "Route " + draft.name() + " has the same condition as an earlier route"));
            if (draft.endpoint == null && draft.keyed == null) {
                problems.add("Route " + draft.name() + " has no rule (say allowedFor(...), even for anyone())");
                continue;
            }
            Optional<Route.Destination<I>> destination = draft.endpoint != null
                    ? endpoint(draft.endpoint).map(Route.Single::new)
                    : byKey(draft);
            destination.ifPresent(checked -> routes.add(
                    new Route<>(draft.method, draft.template, List.copyOf(draft.conditions), checked)));
        }
        return routes;
    }

    private Optional<Route.Destination<I>> byKey(RouteDraft<I> draft) {
        RouteDraft.KeyedDraft<I> keyed = draft.keyed;
        draft.keyed.duplicateKeys.forEach(key -> problems.add(
                "Route " + draft.name() + " key " + key + " is registered twice"));
        if (keyed.endpointsByKey.isEmpty()) {
            problems.add("Route " + draft.name() + " is routed by key but has no keys");
        }
        Optional<BodyToArgument> conversion = bodyConversion(draft.name(), keyed.messageType, keyed.conversion);
        Map<String, Endpoint<I>> endpoints = new LinkedHashMap<>();
        keyed.endpointsByKey.forEach((key, endpoint) -> endpoint(endpoint).ifPresent(
                checked -> endpoints.put(key, checked)));
        if (conversion.isEmpty() || endpoints.size() != keyed.endpointsByKey.size()) {
            return Optional.empty();
        }
        return Optional.of(new Route.ByKey<>(draft.name(), keyed.messageType, conversion.get(), keyed.keyOf,
                Map.copyOf(endpoints)));
    }

    private Optional<Endpoint<I>> endpoint(EndpointDraft<I> draft) {
        if (draft.rule == null) {
            problems.add("Route " + draft.name() + " has no rule (say allowedFor(...), even for anyone())");
            return Optional.empty();
        }
        if (!draft.isAnswered()) {
            problems.add("Route " + draft.name() + " has no function or handler that answers it");
            return Optional.empty();
        }
        Optional<Endpoint.Invocation<I>> invocation = draft.handler != null
                ? Optional.of(handlerInvocation(draft.handler))
                : functionInvocation(draft);
        return invocation.map(checked -> new Endpoint<>(draft.route, draft.key, draft.rule, draft.answerHeaders,
                checked));
    }

    private static <I> Endpoint.Invocation<I> handlerInvocation(LowLevelHandler<I> handler) {
        return (request, body, parsedMessage, caller) -> () -> handler.answerTo(
                new LowLevelRequestValues<>(request, body, caller));
    }

    private record LowLevelRequestValues<I>(Request request, InputStream body, Optional<I> caller)
            implements LowLevelRequest<I> {
    }

    private Optional<Endpoint.Invocation<I>> functionInvocation(EndpointDraft<I> draft) {
        int problemsBefore = problems.size();
        Optional<FeatureProvider> provider = configuration.featureProviders.stream()
                .filter(candidate -> candidate.provides(draft.featureType))
                .findFirst();
        if (provider.isEmpty()) {
            problems.add("Route " + draft.name() + " calls " + draft.featureType.getName()
                    + ", but no feature provider provides it");
        }
        Optional<BodyToArgument> bodyConversion = draft.bodyMode == EndpointDraft.BodyMode.MAPPED
                ? bodyConversion(draft.name(), draft.argumentType, draft.bodyConversion)
                : Optional.empty();
        Optional<ResultToBody> resultConversion = resultConversion(draft);
        if (problems.size() > problemsBefore) {
            return Optional.empty();
        }
        return Optional.of(new FunctionInvocation<>(draft, provider.orElseThrow(), bodyConversion, resultConversion,
                configuration.bodyCapInBytes, configuration.noResultAnswer));
    }

    private Optional<BodyToArgument> bodyConversion(String routeName, Class<?> type, BodyToArgument ownConversion) {
        Optional<BodyToArgument> conversion = ownConversion != null
                ? Optional.of(ownConversion).filter(own -> own.canConvertTo(type))
                : configuration.bodyConversions.stream().filter(candidate -> candidate.canConvertTo(type)).findFirst();
        if (conversion.isEmpty()) {
            problems.add("Route " + routeName + " takes " + type.getName()
                    + ", but no body conversion can produce it");
        }
        return conversion;
    }

    private Optional<ResultToBody> resultConversion(EndpointDraft<I> draft) {
        if (draft.procedure != null) {
            if (draft.resultMode != EndpointDraft.ResultMode.NONE) {
                problems.add("Route " + draft.name() + " says it returns " + draft.resultType.getName()
                        + ", but calls without result");
            }
            return Optional.empty();
        }
        if (draft.resultMode == EndpointDraft.ResultMode.NONE) {
            problems.add("Route " + draft.name() + " calls a function but does not say what it returns");
            return Optional.empty();
        }
        if (draft.resultMode == EndpointDraft.ResultMode.STREAM) {
            return Optional.empty();
        }
        Optional<ResultToBody> conversion = draft.resultConversion != null
                ? Optional.of(draft.resultConversion).filter(own -> own.canConvertFrom(draft.resultType))
                : configuration.resultConversions.stream()
                        .filter(candidate -> candidate.canConvertFrom(draft.resultType))
                        .findFirst();
        if (conversion.isEmpty()) {
            problems.add("Route " + draft.name() + " returns " + draft.resultType.getName()
                    + ", but no result conversion can turn it into a body");
        }
        return conversion;
    }

    /** Calls a function of a feature: body as the route wants it, then the function, then its result. */
    private record FunctionInvocation<I>(EndpointDraft<I> draft,
                                         FeatureProvider provider,
                                         Optional<BodyToArgument> bodyConversion,
                                         Optional<ResultToBody> resultConversion,
                                         int bodyCapInBytes,
                                         Answer noResultAnswer) implements Endpoint.Invocation<I> {

        @Override
        public Endpoint.PreparedCall prepare(Request request, InputStream body, Optional<Object> parsedMessage,
                                             Optional<I> caller) throws Exception {
            Object argument = switch (draft.bodyMode) {
                case NONE -> NoBody.NO_BODY;
                case STREAM -> body;
                case PARSED_MESSAGE -> parsedMessage.orElseThrow();
                case MAPPED -> Objects.requireNonNull(bodyConversion.orElseThrow().convertBody(
                        CappedBodyReading.readText(body, bodyCapInBytes, request),
                        request.header("Content-Type"), draft.argumentType), "body conversion returned null");
            };
            CallValues<Object, I> call = new CallValues<>(argument, request, caller);
            return () -> answer(provider.provide(draft.featureType), call);
        }

        private Answer answer(Object feature, CallValues<Object, I> call) throws Exception {
            if (draft.procedure != null) {
                draft.procedure.apply(feature, call);
                return noResultAnswer;
            }
            Object result = draft.function.apply(feature, call);
            if (result == null) {
                throw new IllegalStateException("Route " + draft.name() + " returned null");
            }
            if (draft.resultMode == EndpointDraft.ResultMode.STREAM) {
                return Answer.status(200).withStream((StreamedBody) result);
            }
            TextBody text = resultConversion.orElseThrow().convertResult(result);
            return Answer.status(200).withText(text.contentType(), text.text());
        }
    }
}
