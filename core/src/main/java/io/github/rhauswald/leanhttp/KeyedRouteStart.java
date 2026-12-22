package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.access.Rule;

/** One key of a {@link KeyedAddress}; next it says who may use it. The function gets the parsed message as body. */
public interface KeyedRouteStart<M, I> {
    FunctionRoute<M, NoResult, I, KeyedAddress<M, I>> allowedFor(Rule<I> rule);
}
