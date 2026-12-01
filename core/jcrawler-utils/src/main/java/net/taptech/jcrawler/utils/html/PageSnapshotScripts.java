package net.taptech.jcrawler.utils.html;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * Browser-side JavaScript used to snapshot a page, shipped verbatim from Crawlee as resources.
 *
 * <p>Ported from {@code packages/utils/src/internals/general.ts} ({@code expandShadowRoots},
 * {@code snapshotPageWithIframes}). Each string is the source of a named function; evaluate it in the page
 * with Playwright's {@code page.evaluate} and call it with {@code document}.
 */
public final class PageSnapshotScripts {

    private static final String EXPAND_SHADOW_ROOTS = load("expand-shadow-roots.js");
    private static final String SNAPSHOT_PAGE = load("snapshot-page.js");

    private PageSnapshotScripts() {
    }

    /** Source of {@code function expandShadowRoots(document) -> string}. */
    public static String expandShadowRoots() {
        return EXPAND_SHADOW_ROOTS;
    }

    /** Source of {@code function snapshotPageWithIframes(document, serialize) -> {html, iframes}}. */
    public static String snapshotPageWithIframes() {
        return SNAPSHOT_PAGE;
    }

    private static String load(String name) {
        String path = "/net/taptech/jcrawler/utils/js/" + name;
        try (InputStream in = PageSnapshotScripts.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
