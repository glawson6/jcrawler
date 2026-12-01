package net.taptech.jcrawler.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Hashing helpers shared by the request model and storages.
 *
 * <p>Ported from {@code packages/core/src/request.ts} ({@code hashPayload}) and
 * {@code packages/core/src/memory-storage/utils.ts} ({@code uniqueKeyToRequestId}) plus
 * {@code cryptoRandomObjectId} of {@code @apify/utilities}.
 */
public final class Hashing {

    /** Length of a request id derived from the unique key. */
    public static final int REQUEST_ID_LENGTH = 15;

    private static final String ALPHANUMERIC = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private Hashing() {
    }

    /** Standard base64 of SHA-256 with {@code +}, {@code /} and {@code =} removed. */
    public static String sha256Base64Stripped(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String encoded = Base64.getEncoder().encodeToString(digest.digest(data));
            return encoded.replace("+", "").replace("/", "").replace("=", "");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public static String sha256Base64Stripped(String data) {
        return sha256Base64Stripped(data.getBytes(StandardCharsets.UTF_8));
    }

    /** The request id for a unique key: the first 15 characters of {@link #sha256Base64Stripped(byte[])}. */
    public static String requestId(String uniqueKey) {
        return sha256Base64Stripped(uniqueKey).substring(0, REQUEST_ID_LENGTH);
    }

    /** The payload hash used in extended unique keys: the first 8 characters of the stripped base64 digest. */
    public static String payloadHash(byte[] payload) {
        return sha256Base64Stripped(payload).substring(0, 8);
    }

    /** A random identifier over {@code [a-zA-Z0-9]}. */
    public static String randomObjectId(int length) {
        if (length <= 0) {
            throw new IllegalArgumentException("length must be positive");
        }
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return sb.toString();
    }
}
