package io.github.rhauswald.leanhttp;

import java.util.Optional;

record CallValues<B, I>(B body, Request request, Optional<I> caller) implements Call<B, I> {

    @Override
    public String pathPart(String name) {
        return request.pathPart(name).orElseThrow(
                () -> new IllegalArgumentException("Route " + request + " has no path part <" + name + ">"));
    }

    @Override
    public Optional<String> queryParameter(String name) {
        return request.queryParameter(name);
    }
}
