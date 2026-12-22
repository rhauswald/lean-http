package io.github.rhauswald.leanhttp.internal;

import java.util.ArrayList;
import java.util.List;

/** Splits a path into its segments: {@code "/"} has none, {@code "/a/"} has {@code "a"} and an empty one. */
public final class PathSegments {
    private PathSegments() {
    }

    public static List<String> split(String path) {
        String withoutLeadingSlash = path.startsWith("/") ? path.substring(1) : path;
        if (withoutLeadingSlash.isEmpty()) {
            return List.of();
        }
        return List.of(withoutLeadingSlash.split("/", -1));
    }

    public static List<String> decode(String rawPath) {
        List<String> decoded = new ArrayList<>();
        for (String segment : split(rawPath)) {
            decoded.add(PercentDecoding.decode(segment, false));
        }
        return decoded;
    }
}
