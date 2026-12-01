package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.errors.CriticalException;

/** A browser could not be launched; critical because retrying requests will not help. */
public class BrowserLaunchException extends CriticalException {
    public BrowserLaunchException(String message, Throwable cause) {
        super(message, cause);
    }
}
