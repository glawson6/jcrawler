package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.CriticalException;

/** No route for the request's label and no default route. Ported from packages/basic-crawler/src/internals/errors.ts. */
public class MissingRouteException extends CriticalException {
    public MissingRouteException(String message) {
        super(message);
    }
}
