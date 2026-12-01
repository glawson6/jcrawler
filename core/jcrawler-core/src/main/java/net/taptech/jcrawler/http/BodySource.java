package net.taptech.jcrawler.http;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Optional;
import java.util.function.Supplier;

/** Request body: in-memory bytes or a re-openable stream. */
public sealed interface BodySource {

    record Bytes(byte[] bytes) implements BodySource {
        @Override
        public InputStream open() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public Optional<Long> length() {
            return Optional.of((long) bytes.length);
        }
    }

    record Streamed(Supplier<InputStream> supplier, Optional<Long> length) implements BodySource {
        @Override
        public InputStream open() {
            return supplier.get();
        }
    }

    InputStream open();

    Optional<Long> length();

    static BodySource of(byte[] bytes) {
        return new Bytes(bytes);
    }

    static BodySource of(String text) {
        return new Bytes(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
