package net.taptech.jcrawler.playwright.utils;

import java.util.Optional;

/** Options of {@link PlaywrightUtils#saveSnapshot}: saves {@code <key>.jpg} and {@code <key>.html} to a key-value store. */
public record SaveSnapshotOptions(String key, int screenshotQuality, boolean saveScreenshot, boolean saveHtml, Optional<String> keyValueStoreName) {

    public SaveSnapshotOptions {
        key = key == null || key.isBlank() ? "SNAPSHOT" : key;
        if (screenshotQuality < 0 || screenshotQuality > 100) throw new IllegalArgumentException("screenshotQuality must be 0..100");
        keyValueStoreName = keyValueStoreName == null ? Optional.empty() : keyValueStoreName;
    }

    public static SaveSnapshotOptions defaults() {
        return new SaveSnapshotOptions("SNAPSHOT", 50, true, true, Optional.empty());
    }

    public static SaveSnapshotOptions key(String key) {
        return new SaveSnapshotOptions(key, 50, true, true, Optional.empty());
    }
}
