package net.taptech.jcrawler.http;

/** How a client treats 3xx responses: follow, return as-is, or throw. */
public enum RedirectMode {
    FOLLOW, MANUAL, ERROR
}
