package io.github.rhauswald.leanhttp;

/** Calls a function of feature {@code F} with the plain values of a call and returns its result. */
@FunctionalInterface
public interface FeatureFunction<F, B, I, R> {
    R apply(F feature, Call<B, I> call) throws Exception;
}
