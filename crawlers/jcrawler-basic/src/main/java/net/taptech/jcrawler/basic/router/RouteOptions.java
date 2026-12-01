package net.taptech.jcrawler.basic.router;

import java.time.Duration;
import java.util.Optional;

/** Per-route overrides. Ported from packages/basic-crawler/src/internals/router.ts ({@code RouteOptions}). */
public record RouteOptions(Optional<Duration> requestHandlerTimeout) {

    public static RouteOptions none() {
        return new RouteOptions(Optional.empty());
    }

    public static RouteOptions timeout(Duration timeout) {
        return new RouteOptions(Optional.of(timeout));
    }
}
