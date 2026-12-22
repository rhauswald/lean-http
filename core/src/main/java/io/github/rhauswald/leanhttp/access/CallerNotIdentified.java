package io.github.rhauswald.leanhttp.access;

/** The route's rule needs an identified caller and no authenticator identified one. Answered 401 by default. */
public final class CallerNotIdentified extends Exception {
    public CallerNotIdentified(String message) {
        super(message);
    }
}
