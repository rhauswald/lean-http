package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.access.Authenticator;
import io.github.rhauswald.leanhttp.access.CallerNotAllowed;
import io.github.rhauswald.leanhttp.access.CallerNotIdentified;
import io.github.rhauswald.leanhttp.access.Identification;
import io.github.rhauswald.leanhttp.internal.CappedBodyReading;
import io.github.rhauswald.leanhttp.internal.PathSegments;
import io.github.rhauswald.leanhttp.internal.PercentDecoding;
import io.github.rhauswald.leanhttp.server.ReceivedRequest;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The one way a request is processed (section 2 of the requirements). Immutable; one instance serves all. */
final class Processing<I> {
    private final List<Route<I>> routes;
    private final List<RequestCheck> checks;
    private final List<Authenticator<I>> authenticators;
    private final List<CallObserver<I>> observers;
    private final Map<Class<? extends Exception>, ExceptionMapper<? extends Exception>> mappers;
    private final FailureReporter failureReporter;
    private final Headers defaultAnswerHeaders;
    private final int bodyCapInBytes;

    Processing(Configuration<I> configuration, List<Route<I>> routes) {
        this.routes = List.copyOf(routes);
        this.checks = List.copyOf(configuration.checks);
        this.authenticators = List.copyOf(configuration.authenticators);
        this.observers = List.copyOf(configuration.observers);
        this.mappers = Map.copyOf(configuration.mappers);
        this.failureReporter = configuration.failureReporter;
        this.defaultAnswerHeaders = configuration.defaultAnswerHeaders;
        this.bodyCapInBytes = configuration.bodyCapInBytes;
    }

    /** What is known about one request while it is processed. */
    private static final class Progress<I> {
        Request request;
        Headers routeHeaders = Headers.none();
        Headers authenticatorHeaders = Headers.none();
        boolean authenticatorsAsked;
        Optional<I> caller = Optional.empty();

        Progress(Request request) {
            this.request = request;
        }
    }

    Answer answerTo(ReceivedRequest received) {
        Progress<I> progress = new Progress<>(new Request(received.method(), received.rawPath(), received.headers(),
                PercentDecoding.decodeQuery(received.rawQuery()), received.sender(), Map.of()));
        Answer answer;
        try {
            answer = routedAnswer(received, progress);
        } catch (Exception exception) {
            answer = mapped(exception, progress.request);
        }
        return reportingWriteFailures(answer
                .withFallbackHeaders(progress.authenticatorHeaders)
                .withFallbackHeaders(progress.routeHeaders)
                .withFallbackHeaders(defaultAnswerHeaders), progress.request);
    }

    private Answer routedAnswer(ReceivedRequest received, Progress<I> progress) throws Exception {
        for (RequestCheck check : checks) {
            Optional<Answer> refusal = check.refusalOf(progress.request);
            if (refusal.isPresent()) {
                return refusal.get();
            }
        }
        List<String> segments = PathSegments.decode(received.rawPath());
        for (Route<I> route : routes) {
            Optional<Request> matched = route.match(progress.request, segments);
            if (matched.isPresent()) {
                progress.request = matched.get();
                return switch (route.destination()) {
                    case Route.Single<I>(Endpoint<I> endpoint) ->
                            called(endpoint, received.body(), Optional.empty(), progress);
                    case Route.ByKey<I> byKey -> calledByKey(byKey, received.body(), progress);
                };
            }
        }
        throw new RouteNotFound("No route for " + progress.request);
    }

    /** Unless a key is open to anyone, nobody identified is refused before the body is read. */
    private Answer calledByKey(Route.ByKey<I> byKey, InputStream body, Progress<I> progress) throws Exception {
        if (!byKey.anyKeyOpenToAnyone() && identified(progress).isEmpty()) {
            throw new CallerNotIdentified(byKey.route() + " needs an identified caller");
        }
        Request request = progress.request;
        String text = CappedBodyReading.readText(body, bodyCapInBytes, request);
        Object message = byKey.conversion().convertBody(text, request.header("Content-Type"), byKey.messageType());
        if (message == null) {
            throw new BodyNotUnderstood("The body conversion of " + byKey.route() + " returned null");
        }
        String key = byKey.keyOf().keyOf(message);
        Endpoint<I> endpoint = byKey.endpointsByKey().get(key);
        if (endpoint == null) {
            throw new RouteNotFound("No function for key " + key + " at " + byKey.route());
        }
        return called(endpoint, body, Optional.of(message), progress);
    }

    private Answer called(Endpoint<I> endpoint, InputStream body, Optional<Object> parsedMessage, Progress<I> progress)
            throws Exception {
        progress.routeHeaders = endpoint.answerHeaders();
        Request request = progress.request;
        Optional<I> caller = Optional.empty();
        try {
            if (!endpoint.rule().isOpenToAnyone()) {
                caller = identified(progress);
            }
            if (!endpoint.rule().allows(caller, request)) {
                throw caller.isPresent()
                        ? new CallerNotAllowed("The caller may not use " + describe(endpoint))
                        : new CallerNotIdentified(describe(endpoint) + " needs an identified caller");
            }
        } catch (Exception refusal) {
            observeAfter(endpoint, caller, request, new CallOutcome.Refused(refusal), Duration.ZERO);
            throw refusal;
        }
        long startedAt = System.nanoTime();
        Answer answer;
        try {
            Endpoint.PreparedCall call = endpoint.invocation().prepare(request, body, parsedMessage, caller);
            for (CallObserver<I> observer : observers) {
                observer.beforeCall(new CallStart<>(endpoint.route(), endpoint.key(), caller, request));
            }
            answer = call.call();
        } catch (Exception exception) {
            observeAfter(endpoint, caller, request, new CallOutcome.Threw(exception), since(startedAt));
            throw exception;
        }
        if (answer.body() instanceof AnswerBody.Streamed(var length, BodyWriter writer)) {
            Optional<I> identified = caller;
            BodyWriter observedWriter = out -> {
                try {
                    writer.writeTo(out);
                } catch (IOException | RuntimeException exception) {
                    observeAfter(endpoint, identified, request, new CallOutcome.Threw(exception), since(startedAt));
                    throw exception;
                }
                observeAfter(endpoint, identified, request, new CallOutcome.Returned(), since(startedAt));
            };
            return new Answer(answer.status(), answer.headers(), new AnswerBody.Streamed(length, observedWriter));
        }
        observeAfter(endpoint, caller, request, new CallOutcome.Returned(), since(startedAt));
        return answer;
    }

    /** Asks the authenticators once per request; the first identity wins. */
    private Optional<I> identified(Progress<I> progress) throws Exception {
        if (progress.authenticatorsAsked) {
            return progress.caller;
        }
        progress.authenticatorsAsked = true;
        for (Authenticator<I> authenticator : authenticators) {
            Identification<I> identification = authenticator.identify(progress.request);
            if (identification instanceof Identification.Identified<I>(I caller, Headers addedToAnswer)) {
                progress.authenticatorHeaders = addedToAnswer;
                progress.caller = Optional.of(caller);
                return progress.caller;
            }
        }
        return Optional.empty();
    }

    private void observeAfter(Endpoint<I> endpoint, Optional<I> caller, Request request, CallOutcome outcome,
                              Duration duration) {
        CallRecord<I> record = new CallRecord<>(endpoint.route(), endpoint.key(), caller, request, outcome, duration);
        for (CallObserver<I> observer : observers) {
            try {
                observer.afterCall(record);
            } catch (Exception exception) {
                failureReporter.report(new Failure(request, exception, Failure.Kind.IN_MAPPER_OR_OBSERVER));
            }
        }
    }

    private Answer mapped(Exception exception, Request request) {
        Class<?> type = exception.getClass();
        while (!mappers.containsKey(type)) {
            type = type.getSuperclass();
        }
        Failure.Kind kind = type == Exception.class ? Failure.Kind.ANSWERED_BY_DEFAULT
                : Failure.Kind.ANSWERED_BY_ITS_MAPPER;
        failureReporter.report(new Failure(request, exception, kind));
        @SuppressWarnings("unchecked")
        ExceptionMapper<Exception> mapper = (ExceptionMapper<Exception>) mappers.get(type);
        try {
            return mapper.answerFor(exception, request);
        } catch (Exception mapperFailure) {
            failureReporter.report(new Failure(request, mapperFailure, Failure.Kind.IN_MAPPER_OR_OBSERVER));
            return Answer.status(500);
        }
    }

    private Answer reportingWriteFailures(Answer answer, Request request) {
        if (!(answer.body() instanceof AnswerBody.Streamed(var length, BodyWriter writer))) {
            return answer;
        }
        BodyWriter reportingWriter = (OutputStream out) -> {
            try {
                writer.writeTo(out);
            } catch (IOException | RuntimeException exception) {
                failureReporter.report(new Failure(request, exception, Failure.Kind.WHILE_WRITING_ANSWER));
                throw exception;
            }
        };
        return new Answer(answer.status(), answer.headers(), new AnswerBody.Streamed(length, reportingWriter));
    }

    private static String describe(Endpoint<?> endpoint) {
        return endpoint.key().map(key -> endpoint.route() + " key " + key).orElse(endpoint.route());
    }

    private static Duration since(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt);
    }
}
