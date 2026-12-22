package io.github.rhauswald.leanhttp;

import java.io.InputStream;
import java.util.Objects;

/** The registration stages of one endpoint; one object serves all of them, the type parameters only guide. */
@SuppressWarnings({"unchecked", "rawtypes"})
final class EndpointStage<I, NEXT> implements AllowedRoute<I, NEXT> {
    private final EndpointDraft<I> draft;
    private final NEXT next;

    EndpointStage(EndpointDraft<I> draft, NEXT next) {
        this.draft = draft;
        this.next = next;
    }

    @Override
    public <B> FunctionRoute<B, NoResult, I, NEXT> taking(Class<B> argumentType) {
        draft.bodyMode = EndpointDraft.BodyMode.MAPPED;
        draft.argumentType = Objects.requireNonNull(argumentType, "argumentType");
        return (FunctionRoute) this;
    }

    @Override
    public <B> FunctionRoute<B, NoResult, I, NEXT> taking(Class<B> argumentType, BodyToArgument conversion) {
        draft.bodyConversion = Objects.requireNonNull(conversion, "conversion");
        return taking(argumentType);
    }

    @Override
    public FunctionRoute<InputStream, NoResult, I, NEXT> takingStream() {
        draft.bodyMode = EndpointDraft.BodyMode.STREAM;
        return (FunctionRoute) this;
    }

    @Override
    public NEXT handledBy(LowLevelHandler<I> handler) {
        draft.handler = Objects.requireNonNull(handler, "handler");
        return next;
    }

    @Override
    public <T> FunctionRoute<NoBody, T, I, NEXT> returning(Class<T> resultType) {
        draft.resultMode = EndpointDraft.ResultMode.CONVERTED;
        draft.resultType = Objects.requireNonNull(resultType, "resultType");
        return (FunctionRoute) this;
    }

    @Override
    public <T> FunctionRoute<NoBody, T, I, NEXT> returning(Class<T> resultType, ResultToBody conversion) {
        draft.resultConversion = Objects.requireNonNull(conversion, "conversion");
        return returning(resultType);
    }

    @Override
    public FunctionRoute<NoBody, StreamedBody, I, NEXT> returningStream() {
        draft.resultMode = EndpointDraft.ResultMode.STREAM;
        draft.resultType = StreamedBody.class;
        return (FunctionRoute) this;
    }

    @Override
    public AllowedRoute<I, NEXT> withAnswerHeader(String name, String value) {
        draft.answerHeaders = draft.answerHeaders.replacing(name, value);
        return this;
    }

    @Override
    public <F> NEXT calling(Class<F> featureType,
                            FeatureFunction<? super F, NoBody, I, ? extends NoResult> function) {
        draft.featureType = Objects.requireNonNull(featureType, "featureType");
        draft.function = (FeatureFunction) Objects.requireNonNull(function, "function");
        return next;
    }

    @Override
    public <F> NEXT callingWithoutResult(Class<F> featureType, FeatureProcedure<? super F, NoBody, I> procedure) {
        draft.featureType = Objects.requireNonNull(featureType, "featureType");
        draft.procedure = (FeatureProcedure) Objects.requireNonNull(procedure, "procedure");
        return next;
    }
}
