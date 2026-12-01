package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.http.HttpClient;

/** The built-in engine: {@link JdkHttpClient}. */
public final class JdkHttpClientEngine implements HttpClientEngine {
    @Override
    public String name() {
        return "jdk";
    }

    @Override
    public HttpClient create() {
        return new JdkHttpClient();
    }
}
