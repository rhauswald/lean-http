package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.time.Duration;
import java.util.Objects;

/**
 * How long the head of a request may take, and how many heads may be unfinished at once. A connection whose TLS
 * handshake and request head take longer is closed, and when all places are taken, the oldest unfinished head
 * goes. So connections that send their head slowly, or never finish it, hold no more than the places there are.
 * Once the head is complete nothing limits the request: its body and its answer may take as long as they take.
 *
 * <p>What the limits do not stop: whoever opens more connections than there are places, in less time than a head
 * takes to arrive, pushes other requests out.
 */
public record RequestHeadLimits(Duration longestTimeForAHead, int mostUnfinishedHeadsAtOnce) {

    /**
     * 30 seconds and 1000 heads. The time is long enough for a slow mobile line: a TLS handshake and a head are a
     * few kilobytes and a few round trips. The places are more than any burst of requests sent in earnest takes.
     */
    public static final RequestHeadLimits DEFAULT = new RequestHeadLimits(Duration.ofSeconds(30), 1000);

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
