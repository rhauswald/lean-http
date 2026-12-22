package io.github.rhauswald.leanhttp;

import java.util.Optional;

/** Turns a request body's text into the argument a function wants. */
public interface BodyToArgument {

    /** Asked when the configuration is built, for every argument type a route takes. */
    boolean canConvertTo(Class<?> argumentType);

    <A> A convertBody(String bodyText, Optional<String> contentType, Class<A> argumentType) throws BodyNotUnderstood;
}
