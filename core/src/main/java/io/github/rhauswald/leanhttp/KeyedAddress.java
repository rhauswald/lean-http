package io.github.rhauswald.leanhttp;

/** An address routed by a key in its parsed body; functions are registered by key. */
public interface KeyedAddress<M, I> {

    KeyedRouteStart<M, I> forKey(String key);

    Configuration<I> endOfAddress();
}
