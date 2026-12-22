package io.github.rhauswald.leanhttp;

import java.util.List;

/** The configuration cannot be built; the message names every route at fault. */
public final class ConfigurationRefused extends RuntimeException {
    private final List<String> problems;

    public ConfigurationRefused(List<String> problems) {
        super("The configuration cannot be built:\n  " + String.join("\n  ", problems));
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }
}
