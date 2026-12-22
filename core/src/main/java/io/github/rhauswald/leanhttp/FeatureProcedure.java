package io.github.rhauswald.leanhttp;

/** Calls a function of feature {@code F} that returns nothing. */
@FunctionalInterface
public interface FeatureProcedure<F, B, I> {
    void apply(F feature, Call<B, I> call) throws Exception;
}
