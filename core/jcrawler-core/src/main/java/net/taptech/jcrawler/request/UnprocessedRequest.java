package net.taptech.jcrawler.request;

import java.util.Optional;

/** One request rejected by a batch add. */
public record UnprocessedRequest(String uniqueKey, String url, Optional<HttpMethod> method) {
}
