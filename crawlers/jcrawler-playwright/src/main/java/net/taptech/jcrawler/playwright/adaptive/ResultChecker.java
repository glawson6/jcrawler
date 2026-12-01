package net.taptech.jcrawler.playwright.adaptive;

import net.taptech.jcrawler.request.Request;

/** Decides whether an HTTP-only attempt's result is acceptable (else the browser is used). */
@FunctionalInterface
public interface ResultChecker {
    boolean accept(AttemptResultView result, Request request);
}
