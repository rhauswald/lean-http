package io.github.rhauswald.leanhttp;

/** How a call ended. */
public sealed interface CallOutcome {

    /** The function or handler returned, and a streamed answer, if any, was written completely. */
    record Returned() implements CallOutcome {
    }

    /** The call did not happen: nobody identified, caller not allowed, or an authenticator refused. */
    record Refused(Exception reason) implements CallOutcome {
    }

    /** Reading the body, a before-call hook, the function, converting its result or writing the answer threw. */
    record Threw(Exception exception) implements CallOutcome {
    }
}
