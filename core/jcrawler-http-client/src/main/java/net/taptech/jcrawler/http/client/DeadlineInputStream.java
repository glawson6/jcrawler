package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.core.CancellationToken;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

/**
 * Wraps a response body so that reading stops when the cancellation token fires or the deadline passes.
 * Closing the underlying JDK body stream aborts the exchange, which is how cancellation unblocks a read.
 */
final class DeadlineInputStream extends InputStream {

    private final InputStream delegate;
    private final CancellationToken cancel;
    private final Optional<Long> deadlineNanos;
    private volatile boolean closed;

    DeadlineInputStream(InputStream delegate, CancellationToken cancel, Optional<Long> deadlineNanos) {
        this.delegate = delegate;
        this.cancel = cancel;
        this.deadlineNanos = deadlineNanos;
        cancel.onCancel(() -> {
            try {
                close();
            } catch (IOException ignored) {
                // best effort
            }
        });
    }

    private void check() throws IOException {
        if (cancel.isCancelled()) {
            close();
            throw new IOException("Request cancelled: " + cancel.reason().orElse("cancelled"));
        }
        if (deadlineNanos.isPresent() && System.nanoTime() >= deadlineNanos.get()) {
            close();
            throw new IOException("Response body read timed out");
        }
    }

    @Override
    public int read() throws IOException {
        check();
        return delegate.read();
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        check();
        return delegate.read(b, off, len);
    }

    @Override
    public int available() throws IOException {
        return delegate.available();
    }

    @Override
    public void close() throws IOException {
        if (!closed) {
            closed = true;
            delegate.close();
        }
    }
}
