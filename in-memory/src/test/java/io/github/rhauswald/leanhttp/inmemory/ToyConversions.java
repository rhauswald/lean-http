package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.BodyNotUnderstood;
import io.github.rhauswald.leanhttp.BodyToArgument;
import io.github.rhauswald.leanhttp.ResultToBody;
import io.github.rhauswald.leanhttp.TextBody;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * A deliberately tiny conversion for the tests, standing in for an object mapper: each type has a function from
 * text and one to text; everything travels as {@code text/plain}.
 */
final class ToyConversions implements BodyToArgument, ResultToBody {
    private final Map<Class<?>, Function<String, ?>> readers = new HashMap<>();
    private final Map<Class<?>, Function<Object, String>> writers = new HashMap<>();

    static ToyConversions forTextAndNumbers() {
        return new ToyConversions()
                .reading(String.class, text -> text)
                .reading(Integer.class, text -> Integer.valueOf(text.strip()))
                .writing(String.class, text -> text)
                .writing(Integer.class, String::valueOf)
                .writing(Long.class, String::valueOf);
    }

    <T> ToyConversions reading(Class<T> type, Function<String, T> reader) {
        readers.put(type, reader);
        return this;
    }

    @SuppressWarnings("unchecked")
    <T> ToyConversions writing(Class<T> type, Function<T, String> writer) {
        writers.put(type, value -> writer.apply((T) value));
        return this;
    }

    @Override
    public boolean canConvertTo(Class<?> argumentType) {
        return readers.containsKey(argumentType);
    }

    @Override
    public <A> A convertBody(String bodyText, Optional<String> contentType, Class<A> argumentType)
            throws BodyNotUnderstood {
        try {
            return argumentType.cast(readers.get(argumentType).apply(bodyText));
        } catch (RuntimeException unreadable) {
            throw new BodyNotUnderstood("Not a " + argumentType.getSimpleName() + ": " + bodyText, unreadable);
        }
    }

    @Override
    public boolean canConvertFrom(Class<?> resultType) {
        return writers.containsKey(resultType);
    }

    @Override
    public TextBody convertResult(Object result) {
        return new TextBody("text/plain; charset=utf-8", writers.get(result.getClass()).apply(result));
    }
}
