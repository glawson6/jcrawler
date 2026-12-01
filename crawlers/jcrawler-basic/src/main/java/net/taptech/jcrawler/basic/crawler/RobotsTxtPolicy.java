package net.taptech.jcrawler.basic.crawler;

import java.util.Optional;

/** Crawlee's {@code respectRobotsTxtFile: boolean | { userAgent }}. */
public record RobotsTxtPolicy(boolean enabled, Optional<String> userAgent) {

    public static RobotsTxtPolicy ignore() {
        return new RobotsTxtPolicy(false, Optional.empty());
    }

    public static RobotsTxtPolicy respect() {
        return new RobotsTxtPolicy(true, Optional.empty());
    }

    public static RobotsTxtPolicy forUserAgent(String userAgent) {
        return new RobotsTxtPolicy(true, Optional.ofNullable(userAgent));
    }

    public String effectiveUserAgent() {
        return userAgent.orElse("*");
    }
}
