package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.SendOptions;

import java.io.IOException;

/** The {@code sendRequest} context helper. */
@FunctionalInterface
public interface SendRequestFunction {
    HttpResponse send(SendRequestOverrides overrides, SendOptions options) throws IOException;
}
