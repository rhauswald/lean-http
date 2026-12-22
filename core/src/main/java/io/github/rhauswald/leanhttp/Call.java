package io.github.rhauswald.leanhttp;

import java.util.Optional;

/**
 * The plain values a function of a feature is called with: the body as its argument type, the named parts of the
 * path, the query parameters and who is asking. It gives no access to the request itself.
 *
 * @param <B> the body's argument type; {@link NoBody} on routes that take none, {@code InputStream} on stream routes
 * @param <I> the type of the callers' identities
 */
public interface Call<B, I> {

    B body();

    /** The decoded named part of the path template; {@code "*"} names the rest matched by a wildcard. */
    String pathPart(String name);

    Optional<String> queryParameter(String name);

    /** Who is asking; empty on routes open to anyone, where no authenticator is asked. */
    Optional<I> caller();
}
