package net.taptech.jcrawler.playwright.utils;

import java.util.Optional;

/** Keys written by {@link PlaywrightUtils#saveSnapshot}. */
public record SaveSnapshotResult(Optional<String> screenshotKey, Optional<String> htmlKey) {
}
