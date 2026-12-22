package io.github.rhauswald.leanhttp.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A path template such as {@code /orders/<id>} or {@code /files/*}, matched against decoded path segments. */
public final class PathTemplate {
    public static final String WILDCARD = "*";

    private sealed interface Part {
    }

    private record Fixed(String text) implements Part {
    }

    private record Named(String name) implements Part {
    }

    private final String template;
    private final List<Part> parts;
    private final boolean endsInWildcard;

    private PathTemplate(String template, List<Part> parts, boolean endsInWildcard) {
        this.template = template;
        this.parts = parts;
        this.endsInWildcard = endsInWildcard;
    }

    public static PathTemplate parse(String template) {
        if (!template.startsWith("/")) {
            throw new IllegalArgumentException("A path template starts with '/': " + template);
        }
        List<String> segments = PathSegments.split(template);
        List<Part> parts = new ArrayList<>();
        Set<String> names = new HashSet<>();
        boolean endsInWildcard = false;
        for (int index = 0; index < segments.size(); index++) {
            String segment = segments.get(index);
            if (segment.equals(WILDCARD)) {
                if (index != segments.size() - 1) {
                    throw new IllegalArgumentException("'*' may only end a path template: " + template);
                }
                endsInWildcard = true;
            } else if (segment.startsWith("<") && segment.endsWith(">") && segment.length() > 2) {
                String name = segment.substring(1, segment.length() - 1);
                if (!names.add(name)) {
                    throw new IllegalArgumentException("Path part <" + name + "> appears twice in " + template);
                }
                parts.add(new Named(name));
            } else {
                parts.add(new Fixed(segment));
            }
        }
        return new PathTemplate(template, List.copyOf(parts), endsInWildcard);
    }

    /** The template with names left out: two templates of the same shape match the same paths. */
    public String shape() {
        StringBuilder shape = new StringBuilder();
        for (Part part : parts) {
            shape.append('/').append(part instanceof Fixed(String text) ? text : "<>");
        }
        return endsInWildcard ? shape + "/*" : shape.isEmpty() ? "/" : shape.toString();
    }

    /** The named parts if the decoded segments match, with {@code "*"} for a wildcard's rest. */
    public Optional<Map<String, String>> match(List<String> segments) {
        boolean lengthFits = endsInWildcard ? segments.size() > parts.size() : segments.size() == parts.size();
        if (!lengthFits) {
            return Optional.empty();
        }
        Map<String, String> named = new LinkedHashMap<>();
        for (int index = 0; index < parts.size(); index++) {
            String segment = segments.get(index);
            switch (parts.get(index)) {
                case Fixed(String text) -> {
                    if (!text.equals(segment)) {
                        return Optional.empty();
                    }
                }
                case Named(String name) -> named.put(name, segment);
            }
        }
        if (endsInWildcard) {
            named.put(WILDCARD, String.join("/", segments.subList(parts.size(), segments.size())));
        }
        return Optional.of(named);
    }

    @Override
    public String toString() {
        return template;
    }
}
