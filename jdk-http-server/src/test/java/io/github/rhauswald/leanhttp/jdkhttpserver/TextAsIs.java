package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.BodyToArgument;

import java.util.Optional;

/** The one body conversion the socket tests need. */
final class TextAsIs implements BodyToArgument {
    @Override
    public boolean canConvertTo(Class<?> argumentType) {
        return argumentType == String.class;
    }

    @Override
    public <A> A convertBody(String bodyText, Optional<String> contentType, Class<A> argumentType) {
        return argumentType.cast(bodyText);
    }
}
