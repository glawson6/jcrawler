package net.taptech.jcrawler.errors;

import java.util.List;

/**
 * Thrown when a request's user data fails route validation.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code RequestValidationError}).
 */
public class RequestValidationException extends NonRetryableException {

    private final String label;
    private final List<String> issues;

    public RequestValidationException(String label, List<String> issues) {
        super("Request validation failed for label '" + label + "': " + String.join("; ", issues));
        this.label = label;
        this.issues = List.copyOf(issues);
    }

    public String label() {
        return label;
    }

    public List<String> issues() {
        return issues;
    }
}
