package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.http.HttpClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * Names and creates {@link HttpClient} engines so the CLI ({@code --engine}) and the Spring Boot starter
 * ({@code jcrawler.http.engine}) can select one by name. Discovered with {@link ServiceLoader}; {@code jdk} is built in.
 */
public interface HttpClientEngine {

    String name();

    HttpClient create();

    static List<HttpClientEngine> available() {
        List<HttpClientEngine> engines = new ArrayList<>();
        ServiceLoader.load(HttpClientEngine.class, HttpClientEngine.class.getClassLoader()).forEach(engines::add);
        ServiceLoader.load(HttpClientEngine.class).forEach(e -> {
            if (engines.stream().noneMatch(x -> x.getClass().equals(e.getClass()))) {
                engines.add(e);
            }
        });
        return engines;
    }

    static Optional<HttpClientEngine> find(String name) {
        return available().stream().filter(e -> e.name().equalsIgnoreCase(name.trim())).findFirst();
    }

    /** Creates the named engine or throws a message listing the available ones. */
    static HttpClient create(String name) {
        return find(name).orElseThrow(() -> new IllegalArgumentException("Unknown HTTP engine '" + name.toLowerCase(Locale.ROOT)
                + "'. Available: " + available().stream().map(HttpClientEngine::name).toList()
                + (available().stream().noneMatch(e -> e.name().equals("netty")) ? " (add jcrawler-http-reactor-netty for 'netty')" : ""))).create();
    }
}
