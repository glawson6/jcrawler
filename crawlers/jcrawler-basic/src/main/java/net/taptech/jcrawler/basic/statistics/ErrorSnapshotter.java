package net.taptech.jcrawler.basic.statistics;

import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.RecordOptions;
import net.taptech.jcrawler.utils.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Saves the HTML (and, for browser contexts, a screenshot) of the page on which an error first occurred into the
 * key-value store under {@code ERROR_SNAPSHOT_<stack hash>_<message prefix>}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/error-snapshotter.ts.
 */
public final class ErrorSnapshotter {

    private static final Logger LOG = LoggerFactory.getLogger(ErrorSnapshotter.class);
    static final int MAX_ERROR_CHARACTERS = 30;
    static final int MAX_HASH_LENGTH = 30;
    static final int MAX_FILENAME_LENGTH = 250;
    static final String BASE_MESSAGE = "An error occurred";
    static final String SNAPSHOT_PREFIX = "ERROR_SNAPSHOT";

    /** What a context can offer for a snapshot: an HTML body and/or a browser snapshot saver. */
    public interface SnapshotSource {
        Optional<String> body();

        /** Browser contexts: saves {@code <key>.jpg} and {@code <key>.html} via the page. */
        default Optional<SnapshotSaver> snapshotSaver() {
            return Optional.empty();
        }

        Optional<KeyValueStore> keyValueStore();
    }

    @FunctionalInterface
    public interface SnapshotSaver {
        void saveSnapshot(String key) throws Exception;
    }

    public record ErrorSnapshot(Optional<String> screenshotFileName, Optional<String> screenshotFileUrl,
                                Optional<String> htmlFileName, Optional<String> htmlFileUrl) {
        public static ErrorSnapshot none() {
            return new ErrorSnapshot(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        }
    }

    public ErrorSnapshot captureSnapshot(Throwable error, SnapshotSource source) {
        try {
            Optional<KeyValueStore> kvs = source.keyValueStore();
            Optional<String> body = source.body();
            Optional<SnapshotSaver> saver = source.snapshotSaver();
            if (kvs.isEmpty() || (body.isEmpty() && saver.isEmpty())) {
                return ErrorSnapshot.none();
            }
            String fileName = generateFilename(error);
            Optional<String> screenshot = Optional.empty();
            Optional<String> html = Optional.empty();
            if (saver.isPresent()) {
                try {
                    saver.get().saveSnapshot(fileName);
                    screenshot = Optional.of(fileName + ".jpg");
                    html = Optional.of(fileName + ".html");
                } catch (Exception e) {
                    LOG.debug("Browser snapshot failed: {}", e.toString());
                }
            }
            if (html.isEmpty() && body.isPresent()) {
                html = saveHtml(body.get(), kvs.get(), fileName);
            }
            KeyValueStore store = kvs.get();
            return new ErrorSnapshot(screenshot, screenshot.flatMap(store::getPublicUrl), html, html.flatMap(store::getPublicUrl));
        } catch (RuntimeException e) {
            LOG.debug("Error snapshot failed: {}", e.toString());
            return ErrorSnapshot.none();
        }
    }

    private Optional<String> saveHtml(String html, KeyValueStore store, String fileName) {
        try {
            store.setValue(fileName, html, RecordOptions.contentType("text/html"));
            return Optional.of(fileName);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** {@code ERROR_SNAPSHOT_<sha1(stack) first 30>_<message first 30>} with non-word runs replaced by dashes, max 250 chars. */
    static String generateFilename(Throwable error) {
        String stack = stackString(error);
        String hash = sha1Hex(stack.isEmpty() ? String.valueOf(error.getMessage()) : stack);
        hash = hash.substring(0, Math.min(MAX_HASH_LENGTH, hash.length()));
        String message = error.getMessage() == null || error.getMessage().isEmpty() ? BASE_MESSAGE : error.getMessage();
        String prefix = message.substring(0, Math.min(MAX_ERROR_CHARACTERS, message.length())).trim();
        String name = (SNAPSHOT_PREFIX + "_" + sanitize(hash) + "_" + sanitize(prefix)).replaceAll("\\W+", "-");
        return name.substring(0, Math.min(MAX_FILENAME_LENGTH, name.length()));
    }

    private static String sanitize(String s) {
        return s.replaceAll("^\\W+|\\W+$", "");
    }

    private static String stackString(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (StackTraceElement e : t.getStackTrace()) {
            sb.append(e).append('\n');
        }
        return sb.toString();
    }

    private static String sha1Hex(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            return Hashing.sha256Base64Stripped(s.getBytes(StandardCharsets.UTF_8));
        }
    }
}
