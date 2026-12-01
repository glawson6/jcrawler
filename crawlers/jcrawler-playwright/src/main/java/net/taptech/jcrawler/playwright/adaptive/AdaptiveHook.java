package net.taptech.jcrawler.playwright.adaptive;

/** A pre- or post-navigation hook of the adaptive crawler. */
@FunctionalInterface
public interface AdaptiveHook {
    void run(AdaptiveHookContext context) throws Exception;
}
