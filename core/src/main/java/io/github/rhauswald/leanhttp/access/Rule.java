package io.github.rhauswald.leanhttp.access;

import io.github.rhauswald.leanhttp.Request;

import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * Who may use a route. Every route states one. Define the rules of an application once, for example
 * {@code static Rule<Caller> admins() { return callersWhere(Caller::isAdmin); }}, and use them everywhere.
 *
 * @param <I> the type of the callers' identities
 */
public final class Rule<I> {

    @FunctionalInterface
    private interface Allowance<I> {
        boolean allows(Optional<I> caller, Request request);
    }

    private final boolean openToAnyone;
    private final Allowance<I> allowance;

    private Rule(boolean openToAnyone, Allowance<I> allowance) {
        this.openToAnyone = openToAnyone;
        this.allowance = allowance;
    }

    /** Anyone, identified or not. No authenticator is asked on routes with this rule. */
    public static <I> Rule<I> anyone() {
        return new Rule<>(true, (caller, request) -> true);
    }

    public static <I> Rule<I> anyIdentifiedCaller() {
        return new Rule<>(false, (caller, request) -> caller.isPresent());
    }

    public static <I> Rule<I> callersWhere(Predicate<? super I> allowed) {
        return new Rule<>(false, (caller, request) -> caller.filter(allowed).isPresent());
    }

    public static <I> Rule<I> callersWhere(BiPredicate<? super I, Request> allowed) {
        return new Rule<>(false,
                (caller, request) -> caller.filter(identity -> allowed.test(identity, request)).isPresent());
    }

    public Rule<I> or(Rule<I> other) {
        return new Rule<>(openToAnyone || other.openToAnyone,
                (caller, request) -> allows(caller, request) || other.allows(caller, request));
    }

    public Rule<I> and(Rule<I> other) {
        return new Rule<>(openToAnyone && other.openToAnyone,
                (caller, request) -> allows(caller, request) && other.allows(caller, request));
    }

    public boolean isOpenToAnyone() {
        return openToAnyone;
    }

    public boolean allows(Optional<I> caller, Request request) {
        return allowance.allows(caller, request);
    }
}
