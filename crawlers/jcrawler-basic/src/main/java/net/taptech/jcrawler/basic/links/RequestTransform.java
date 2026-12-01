package net.taptech.jcrawler.basic.links;

import net.taptech.jcrawler.request.RequestOptions;

/** Crawlee's {@code transformRequestFunction}: adjust or drop a request before it is enqueued. */
@FunctionalInterface
public interface RequestTransform {
    Transform apply(RequestOptions original) throws Exception;
}
