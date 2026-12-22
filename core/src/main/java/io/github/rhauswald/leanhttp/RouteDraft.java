package io.github.rhauswald.leanhttp;

import io.github.rhauswald.leanhttp.internal.PathTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/** One registered condition and what it leads to, as registered so far. */
final class RouteDraft<I> {
    final Optional<String> method;
    final Optional<PathTemplate> template;
    final List<Predicate<Request>> conditions = new ArrayList<>();
    final List<String> conditionDescriptions = new ArrayList<>();
    EndpointDraft<I> endpoint;
    KeyedDraft<I> keyed;

    static final class KeyedDraft<I> {
        Class<?> messageType;
        KeyOfMessage<Object> keyOf;
        BodyToArgument conversion;
        final Map<String, EndpointDraft<I>> endpointsByKey = new LinkedHashMap<>();
        final List<String> duplicateKeys = new ArrayList<>();
    }

    RouteDraft(Optional<String> method, Optional<PathTemplate> template) {
        this.method = method;
        this.template = template;
    }

    String name() {
        String condition = String.join(" and ", conditionDescriptions);
        if (template.isEmpty()) {
            return "when " + condition;
        }
        String path = method.orElse("") + " " + template.get();
        return conditionDescriptions.isEmpty() ? path : path + " when " + condition;
    }

    /** Same method and template shape, and no further condition: two such routes are duplicates. */
    Optional<String> plainShape() {
        if (!conditions.isEmpty() || template.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(method.orElse("") + " " + template.get().shape());
    }
}
