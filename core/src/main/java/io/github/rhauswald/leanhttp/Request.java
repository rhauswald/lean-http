package io.github.rhauswald.leanhttp;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * A received request without its body: what checks, conditions, authenticators, rules and exception mappers see.
 *
 * @param path       the path as received, still percent-encoded
 * @param query      the decoded query parameters
 * @param pathParts  the decoded named parts of the matched path template ({@code "*"} for a wildcard's rest);
 *                   empty before routing
 */
public record Request(String method,
                      String path,
                      Headers headers,
                      Map<String, List<String>> query,
                      InetSocketAddress sender,
                      Map<String, String> pathParts) {

    public Request {
        query = query.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
        pathParts = Map.copyOf(pathParts);
    }

    public Optional<String> header(String name) {
        return headers.first(name);
    }

    public Optional<String> queryParameter(String name) {
        return query.getOrDefault(name, List.of()).stream().findFirst();
    }

    public Optional<String> pathPart(String name) {
        return Optional.ofNullable(pathParts.get(name));
    }

    public Request withPathParts(Map<String, String> parts) {
        return new Request(method, path, headers, query, sender, parts);
    }

    @Override
    public String toString() {
        return method + " " + path;
    }
}
