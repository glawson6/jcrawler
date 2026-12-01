package net.taptech.jcrawler.basic.router;

import net.taptech.jcrawler.errors.RequestValidationException;

import java.util.Map;

/**
 * Validates (and may coerce) a request's {@code userData} for a label; the Java stand-in for Crawlee's
 * Standard Schema route schemas. The map passed in includes the {@code label} key.
 */
@FunctionalInterface
public interface UserDataValidator {
    Map<String, Object> validate(String label, Map<String, Object> userData) throws RequestValidationException;
}
