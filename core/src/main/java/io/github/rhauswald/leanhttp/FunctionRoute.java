package io.github.rhauswald.leanhttp;

/**
 * A route that will call a function of a feature.
 *
 * @param <B>    the body's argument type
 * @param <R>    the result type; {@link NoResult} until {@code returning} says it
 * @param <I>    the type of the callers' identities
 * @param <NEXT> where the configuration goes on after this route
 */
public interface FunctionRoute<B, R, I, NEXT> {

    /** The result becomes the body through the configured {@link ResultToBody}. */
    <T> FunctionRoute<B, T, I, NEXT> returning(Class<T> resultType);

    <T> FunctionRoute<B, T, I, NEXT> returning(Class<T> resultType, ResultToBody conversion);

    /** The function returns a {@link StreamedBody}, written while it is sent. */
    FunctionRoute<B, StreamedBody, I, NEXT> returningStream();

    /** Sets a header on every answer of this route, overriding a default header of the same name. */
    FunctionRoute<B, R, I, NEXT> withAnswerHeader(String name, String value);

    <F> NEXT calling(Class<F> featureType, FeatureFunction<? super F, B, I, ? extends R> function);

    /** The answer is the configured answer for functions without result, 200 with an empty body by default. */
    <F> NEXT callingWithoutResult(Class<F> featureType, FeatureProcedure<? super F, B, I> procedure);
}
