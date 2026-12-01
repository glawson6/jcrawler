package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.NonRetryableException;

/** Thrown when response-derived context members are used on a {@code skipNavigation} request. Ported from packages/basic-crawler/src/internals/errors.ts. */
public class NavigationSkippedException extends NonRetryableException {
    public NavigationSkippedException(String message) {
        super(message);
    }
}
