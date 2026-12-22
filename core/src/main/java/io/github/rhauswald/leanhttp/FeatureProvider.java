package io.github.rhauswald.leanhttp;

import java.util.List;

/**
 * Answers for features: given a feature's type, returns the object whose function is called. Asked once per call,
 * so a provider may hand out a fresh or request-scoped object. The framework never constructs a feature.
 */
public interface FeatureProvider {

    /** Asked when the configuration is built, for every feature type a route calls. */
    boolean provides(Class<?> featureType);

    <F> F provide(Class<F> featureType);

    /** Provides each of the given objects for its own type and every type it implements or extends. */
    static FeatureProvider ofObjects(Object... features) {
        List<Object> objects = List.of(features);
        return new FeatureProvider() {
            @Override
            public boolean provides(Class<?> featureType) {
                return objects.stream().anyMatch(featureType::isInstance);
            }

            @Override
            public <F> F provide(Class<F> featureType) {
                return objects.stream()
                        .filter(featureType::isInstance)
                        .map(featureType::cast)
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("No object for " + featureType.getName()));
            }
        };
    }
}
