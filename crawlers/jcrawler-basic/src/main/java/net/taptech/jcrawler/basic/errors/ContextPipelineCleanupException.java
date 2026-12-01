package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.CriticalException;

/** A pipeline cleanup threw; critical. Ported from packages/basic-crawler/src/internals/errors.ts. */
public class ContextPipelineCleanupException extends CriticalException {
    public ContextPipelineCleanupException(Throwable cause) {
        super("Context pipeline cleanup failed: " + cause, cause);
    }
}
