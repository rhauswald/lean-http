package io.github.rhauswald.leanhttp.example;

import io.github.rhauswald.leanhttp.BodyNotUnderstood;
import io.github.rhauswald.leanhttp.BodyToArgument;
import io.github.rhauswald.leanhttp.ResultToBody;
import io.github.rhauswald.leanhttp.TextBody;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A deliberately tiny body format standing in for JSON, which lean-http leaves to the application: one
 * {@code name: value} pair per line.
 */
public final class ToyFormat implements BodyToArgument, ResultToBody {
    private static final String CONTENT_TYPE = "text/plain; charset=utf-8";

    @Override
    public boolean canConvertTo(Class<?> argumentType) {
        return argumentType == RpcCall.class;
    }

    @Override
    public <A> A convertBody(String bodyText, Optional<String> contentType, Class<A> argumentType)
            throws BodyNotUnderstood {
        Map<String, String> fields = new HashMap<>();
        for (String line : bodyText.split("\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                fields.put(line.substring(0, colon).strip(), line.substring(colon + 1).strip());
            }
        }
        if (!fields.containsKey("function")) {
            throw new BodyNotUnderstood("A call names its function");
        }
        return argumentType.cast(new RpcCall(fields.get("function"), fields.getOrDefault("argument", "")));
    }

    @Override
    public boolean canConvertFrom(Class<?> resultType) {
        return resultType == Notes.Note.class || resultType == Integer.class || resultType == Long.class;
    }

    @Override
    public TextBody convertResult(Object result) {
        if (result instanceof Notes.Note(int number, String text, String author)) {
            return new TextBody(CONTENT_TYPE, "number: " + number + "\ntext: " + text + "\nauthor: " + author);
        }
        return new TextBody(CONTENT_TYPE, "value: " + result);
    }
}
