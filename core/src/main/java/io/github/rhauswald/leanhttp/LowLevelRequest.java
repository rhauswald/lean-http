package io.github.rhauswald.leanhttp;

import java.io.InputStream;
import java.util.Optional;

/** What a {@link LowLevelHandler} gets: the request, its untouched body stream, and who is asking. */
public interface LowLevelRequest<I> {

    Request request();

    InputStream body();

    Optional<I> caller();
}
