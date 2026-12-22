package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.access.Authenticator;
import io.github.rhauswald.leanhttp.access.CallerNotAllowed;
import io.github.rhauswald.leanhttp.access.CallerNotIdentified;
import io.github.rhauswald.leanhttp.internal.PathTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The configuration of a {@link LeanHttp}, read as sentences: {@code get("/notes/<id>").allowedFor(admins())
 * .returning(Note.class).calling(Notes.class, (notes, call) -> notes.find(call.pathPart("id")))}.
 * The first registered route that matches a request answers it.
 *
 * @param <I> the type of the callers' identities
 */
public final class Configuration<I> {
    static final int DEFAULT_BODY_CAP_IN_BYTES = 1024 * 1024;

    final List<RouteDraft<I>> routes = new ArrayList<>();
    final List<FeatureProvider> featureProviders = new ArrayList<>();
    final List<BodyToArgument> bodyConversions = new ArrayList<>();
    final List<ResultToBody> resultConversions = new ArrayList<>();
    final List<Authenticator<I>> authenticators = new ArrayList<>();
    final List<RequestCheck> checks = new ArrayList<>();
    final List<CallObserver<I>> observers = new ArrayList<>();
    final Map<Class<? extends Exception>, ExceptionMapper<? extends Exception>> mappers = new LinkedHashMap<>();
    FailureReporter failureReporter = FailureReporter.toSystemLogger();
    Headers defaultAnswerHeaders = Headers.none();
    Answer noResultAnswer = Answer.status(200);
    int bodyCapInBytes = DEFAULT_BODY_CAP_IN_BYTES;

    Configuration() {
        mappers.put(Exception.class, (exception, request) -> Answer.status(500));
        mappers.put(RouteNotFound.class, (exception, request) -> Answer.status(404));
        mappers.put(BodyNotUnderstood.class, (exception, request) -> Answer.status(400));
        mappers.put(BodyTooLarge.class, (exception, request) -> Answer.status(413));
        mappers.put(CallerNotIdentified.class, (exception, request) -> Answer.status(401));
        mappers.put(CallerNotAllowed.class, (exception, request) -> Answer.status(403));
    }

    /** Features are these objects, each for its own type and every type it implements or extends. */
    public Configuration<I> withFeatures(Object... features) {
        return withFeatureProvider(FeatureProvider.ofObjects(features));
    }

    /** Providers are asked in the order they were added; the first that provides a type answers for it. */
    public Configuration<I> withFeatureProvider(FeatureProvider provider) {
        featureProviders.add(Objects.requireNonNull(provider, "provider"));
        return this;
    }

    /** Conversions are asked in the order they were added; a route may bring its own. */
    public Configuration<I> convertingBodiesWith(BodyToArgument conversion) {
        bodyConversions.add(Objects.requireNonNull(conversion, "conversion"));
        return this;
    }

    /** Conversions are asked in the order they were added; a route may bring its own. */
    public Configuration<I> convertingResultsWith(ResultToBody conversion) {
        resultConversions.add(Objects.requireNonNull(conversion, "conversion"));
        return this;
    }

    /** Authenticators are asked in the order they were added, except on routes open to anyone. */
    public Configuration<I> identifyingCallersWith(Authenticator<I> authenticator) {
        authenticators.add(Objects.requireNonNull(authenticator, "authenticator"));
        return this;
    }

    public Configuration<I> checkingBeforeRouting(RequestCheck check) {
        checks.add(Objects.requireNonNull(check, "check"));
        return this;
    }

    public Configuration<I> observingCallsWith(CallObserver<I> observer) {
        observers.add(Objects.requireNonNull(observer, "observer"));
        return this;
    }

    /**
     * Answers exceptions of {@code type} and its subtypes with {@code mapper}, unless a mapper for a more specific
     * type exists. Mapping {@code Exception.class} replaces the default for everything else (500, empty body);
     * mapping {@code RouteNotFound}, {@code CallerNotIdentified}, {@code CallerNotAllowed}, {@code BodyTooLarge}
     * or {@code BodyNotUnderstood} replaces the not-found, refusal and body answers.
     */
    public <E extends Exception> Configuration<I> mapping(Class<E> type, ExceptionMapper<? super E> mapper) {
        mappers.put(Objects.requireNonNull(type, "type"), Objects.requireNonNull(mapper, "mapper"));
        return this;
    }

    public Configuration<I> reportingFailuresTo(FailureReporter reporter) {
        failureReporter = Objects.requireNonNull(reporter, "reporter");
        return this;
    }

    /** A header on every answer that does not set it itself or through its route. */
    public Configuration<I> withDefaultAnswerHeader(String name, String value) {
        defaultAnswerHeaders = defaultAnswerHeaders.replacing(name, value);
        return this;
    }

    /** The answer of functions called without result; 200 with an empty body unless set here. */
    public Configuration<I> answeringNoResultWith(Answer answer) {
        noResultAnswer = Objects.requireNonNull(answer, "answer");
        return this;
    }

    /** The size cap of bodies read as text; 1 MB unless set here. Over the cap: {@link BodyTooLarge}. */
    public Configuration<I> limitingMappedBodiesTo(int bytes) {
        if (bytes < 0 || bytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("A body cap is between 0 and " + (Integer.MAX_VALUE - 1));
        }
        bodyCapInBytes = bytes;
        return this;
    }

    /** Applies a part of the configuration kept elsewhere, for example all routes of one feature. */
    public Configuration<I> including(Consumer<Configuration<I>> part) {
        part.accept(this);
        return this;
    }

    public RouteStart<I> get(String pathTemplate) {
        return route("GET", pathTemplate);
    }

    public RouteStart<I> post(String pathTemplate) {
        return route("POST", pathTemplate);
    }

    public RouteStart<I> put(String pathTemplate) {
        return route("PUT", pathTemplate);
    }

    public RouteStart<I> patch(String pathTemplate) {
        return route("PATCH", pathTemplate);
    }

    public RouteStart<I> delete(String pathTemplate) {
        return route("DELETE", pathTemplate);
    }

    public RouteStart<I> route(String method, String pathTemplate) {
        return start(new RouteDraft<>(Optional.of(method), Optional.of(PathTemplate.parse(pathTemplate))));
    }

    /** A route by a condition of its own, on any method and path. */
    public RouteStart<I> routeWhen(String description, Predicate<Request> condition) {
        return start(new RouteDraft<I>(Optional.empty(), Optional.empty())).when(description, condition);
    }

    /** @throws ConfigurationRefused naming every route that has no rule, is a duplicate or cannot be served */
    public LeanHttp<I> build() {
        return new LeanHttp<>(ConfigurationCheck.checkedProcessing(this));
    }

    private RouteStart<I> start(RouteDraft<I> draft) {
        routes.add(draft);
        return new RouteStartStage<>(draft, this);
    }
}
