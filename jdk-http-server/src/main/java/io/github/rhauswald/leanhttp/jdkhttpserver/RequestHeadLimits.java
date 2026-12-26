package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.time.Duration;
import java.util.Objects;

/**
 * How long the head of a request may take, and how many heads may be unfinished at once. A connection whose TLS
 * handshake and request head take longer is closed, and when all places are taken, the oldest unfinished head
 * goes: connections opened and left on purpose cannot keep others out. Once the head is complete nothing limits
 * the request: its body and its answer may take as long as they take.
 */
public record RequestHeadLimits(Duration longestTimeForAHead, int mostUnfinishedHeadsAtOnce) {

    /**
     * 30 seconds and 50 heads. The time is long enough for a slow mobile line: a TLS handshake and a head are a few
     * kilobytes and a few round trips. A browser opens at most six connections to one address; the rest leaves
     * room for other browsers and devices.
     */
    public static final RequestHeadLimits DEFAULT = new RequestHeadLimits(Duration.ofSeconds(30), 50);

    public RequestHeadLimits {
        Objects.requireNonNull(longestTimeForAHead, "longestTimeForAHead");
        if (!longestTimeForAHead.isPositive()) {
            throw new IllegalArgumentException("The time for a request head must be longer than nothing.");
        }
        if (mostUnfinishedHeadsAtOnce < 1) {
            throw new IllegalArgumentException("At least one request head must be allowed at a time.");
        }
    }
}
