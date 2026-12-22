package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Configuration;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.access.Authenticators;

import java.util.Optional;

/** A configuration start shared by the requirement tests: toy conversions, admins and agents by bearer token. */
final class Fixtures {
    static final String ADMIN_TOKEN = "admin-token";
    static final String AGENT_TOKEN = "agent-token";

    private Fixtures() {
    }

    static Configuration<Caller> configuration(Object... features) {
        ToyConversions conversions = ToyConversions.forTextAndNumbers();
        return LeanHttp.forCallersOfType(Caller.class)
                .withFeatures(features)
                .convertingBodiesWith(conversions)
                .convertingResultsWith(conversions)
                .reportingFailuresTo(failure -> {
                })
                .identifyingCallersWith(Authenticators.byBearerToken(Fixtures::callerFor));
    }

    static InMemoryServer serve(Configuration<Caller> configuration) {
        return InMemoryServer.serving(configuration.build());
    }

    private static Optional<Caller> callerFor(String token) {
        return switch (token) {
            case ADMIN_TOKEN -> Optional.of(new Caller.Admin("ada"));
            case AGENT_TOKEN -> Optional.of(new Caller.Agent("bot"));
            default -> Optional.empty();
        };
    }

    static String bearer(String token) {
        return "Bearer " + token;
    }
}
