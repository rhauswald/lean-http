package io.github.rhauswald.leanhttp;

/** Turns what a function returned into an answer's body text and content type. */
public interface ResultToBody {

    /** Asked when the configuration is built, for every result type a route returns. */
    boolean canConvertFrom(Class<?> resultType);

    TextBody convertResult(Object result) throws Exception;
}
