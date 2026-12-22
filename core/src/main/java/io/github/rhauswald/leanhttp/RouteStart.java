package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.access.Rule;

import java.util.function.Predicate;

/** A route whose condition is known; next it says who may use it, or that a key in the body routes further. */
public interface RouteStart<I> {

    /** Narrows the condition by any predicate over the request; the description names the route in messages. */
    RouteStart<I> when(String description, Predicate<Request> condition);

    AllowedRoute<I, Configuration<I>> allowedFor(Rule<I> rule);

    /**
     * Makes this address the home of several functions: its body is read with the size cap and converted once
     * into {@code messageType} by the configured {@link BodyToArgument}, and the function registered for
     * {@code keyOf(message)} answers. Each key states its own rule.
     */
    <M> KeyedAddress<M, I> routedByKey(Class<M> messageType, KeyOfMessage<M> keyOf);

    /** As {@link #routedByKey(Class, KeyOfMessage)}, converting the body with {@code conversion}. */
    <M> KeyedAddress<M, I> routedByKey(Class<M> messageType, KeyOfMessage<M> keyOf, BodyToArgument conversion);
}
