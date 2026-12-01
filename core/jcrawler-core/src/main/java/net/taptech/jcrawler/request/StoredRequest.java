package net.taptech.jcrawler.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Wire / on-disk shape of a request (Crawlee's {@code RequestSchema}). Lenient: unknown fields ignored,
 * optional fields may be null.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StoredRequest(
        String id,
        String url,
        String uniqueKey,
        String method,
        String payload,
        Boolean noRetry,
        Integer retryCount,
        List<String> errorMessages,
        Map<String, String> headers,
        Map<String, Object> userData,
        String handledAt,
        String loadedUrl) {
}
