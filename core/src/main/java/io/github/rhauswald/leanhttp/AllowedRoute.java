package io.github.rhauswald.leanhttp;

import java.io.InputStream;

/** A route whose rule is stated; next it says how it takes its body and what answers it. */
public interface AllowedRoute<I, NEXT> extends FunctionRoute<NoBody, NoResult, I, NEXT> {

    /** The body is read as text, up to the size cap, and converted by the configured {@link BodyToArgument}. */
    <B> FunctionRoute<B, NoResult, I, NEXT> taking(Class<B> argumentType);

    <B> FunctionRoute<B, NoResult, I, NEXT> taking(Class<B> argumentType, BodyToArgument conversion);

    /** The function gets the body stream untouched: nothing read before, nothing buffered, no size cap. */
    FunctionRoute<InputStream, NoResult, I, NEXT> takingStream();

    NEXT handledBy(LowLevelHandler<I> handler);

    @Override
    AllowedRoute<I, NEXT> withAnswerHeader(String name, String value);
}
