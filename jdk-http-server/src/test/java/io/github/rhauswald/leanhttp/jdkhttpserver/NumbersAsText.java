package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.ResultToBody;
import io.github.rhauswald.leanhttp.TextBody;

/** The one result conversion the socket tests need. */
final class NumbersAsText implements ResultToBody {
    @Override
    public boolean canConvertFrom(Class<?> resultType) {
        return resultType == Long.class || resultType == String.class;
    }

    @Override
    public TextBody convertResult(Object result) {
        return new TextBody("text/plain; charset=utf-8", String.valueOf(result));
    }
}
