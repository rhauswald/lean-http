package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.access.Rule;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

final class RouteStartStage<I> implements RouteStart<I> {
    private final RouteDraft<I> draft;
    private final Configuration<I> configuration;

    RouteStartStage(RouteDraft<I> draft, Configuration<I> configuration) {
        this.draft = draft;
        this.configuration = configuration;
    }

    @Override
    public RouteStart<I> when(String description, Predicate<Request> condition) {
        draft.conditionDescriptions.add(Objects.requireNonNull(description, "description"));
        draft.conditions.add(Objects.requireNonNull(condition, "condition"));
        return this;
    }

    @Override
    public AllowedRoute<I, Configuration<I>> allowedFor(Rule<I> rule) {
        draft.endpoint = new EndpointDraft<>(draft.name(), Optional.empty());
        draft.endpoint.rule = Objects.requireNonNull(rule, "rule");
        return new EndpointStage<>(draft.endpoint, configuration);
    }

    @Override
    public <M> KeyedAddress<M, I> routedByKey(Class<M> messageType, KeyOfMessage<M> keyOf) {
        RouteDraft.KeyedDraft<I> keyed = new RouteDraft.KeyedDraft<>();
        keyed.messageType = Objects.requireNonNull(messageType, "messageType");
        @SuppressWarnings("unchecked")
        KeyOfMessage<Object> anyKeyOf = (KeyOfMessage<Object>) Objects.requireNonNull(keyOf, "keyOf");
        keyed.keyOf = anyKeyOf;
        draft.keyed = keyed;
        return new KeyedAddressStage<>(draft, configuration);
    }

    @Override
    public <M> KeyedAddress<M, I> routedByKey(Class<M> messageType, KeyOfMessage<M> keyOf,
                                              BodyToArgument conversion) {
        KeyedAddress<M, I> address = routedByKey(messageType, keyOf);
        draft.keyed.conversion = Objects.requireNonNull(conversion, "conversion");
        return address;
    }

    private static final class KeyedAddressStage<M, I> implements KeyedAddress<M, I> {
        private final RouteDraft<I> draft;
        private final Configuration<I> configuration;

        KeyedAddressStage(RouteDraft<I> draft, Configuration<I> configuration) {
            this.draft = draft;
            this.configuration = configuration;
        }

        @Override
        public KeyedRouteStart<M, I> forKey(String key) {
            Objects.requireNonNull(key, "key");
            EndpointDraft<I> endpoint = new EndpointDraft<>(draft.name(), Optional.of(key));
            endpoint.bodyMode = EndpointDraft.BodyMode.PARSED_MESSAGE;
            endpoint.argumentType = draft.keyed.messageType;
            if (draft.keyed.endpointsByKey.putIfAbsent(key, endpoint) != null) {
                draft.keyed.duplicateKeys.add(key);
            }
            return rule -> {
                endpoint.rule = Objects.requireNonNull(rule, "rule");
                @SuppressWarnings({"unchecked", "rawtypes"})
                FunctionRoute<M, NoResult, I, KeyedAddress<M, I>> stage = (FunctionRoute) new EndpointStage<>(
                        endpoint, this);
                return stage;
            };
        }

        @Override
        public Configuration<I> endOfAddress() {
            return configuration;
        }
    }
}
