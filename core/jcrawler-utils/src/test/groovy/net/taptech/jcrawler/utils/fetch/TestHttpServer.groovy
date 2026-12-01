package net.taptech.jcrawler.utils.fetch

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A tiny local HTTP server for specs: register a path with a status, headers and body. */
class TestHttpServer implements AutoCloseable {

    static class Route {
        int status
        Map<String, String> headers
        byte[] body
        long delayMillis
    }

    private final HttpServer server
    final Map<String, Route> routes = new ConcurrentHashMap<>()
    final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>()

    final String host

    TestHttpServer(String host = "127.0.0.1") {
        this.host = host
        server = HttpServer.create(new InetSocketAddress(host, 0), 0)
        server.createContext("/") { HttpExchange exchange ->
            String path = exchange.requestURI.path
            hits.computeIfAbsent(path) { new AtomicInteger() }.incrementAndGet()
            Route route = routes[path]
            if (route == null) {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
                return
            }
            if (route.delayMillis > 0) {
                Thread.sleep(route.delayMillis)
            }
            route.headers.each { k, v -> exchange.responseHeaders.add(k, v) }
            boolean head = exchange.requestMethod == "HEAD"
            exchange.sendResponseHeaders(route.status, head || route.body.length == 0 ? -1 : route.body.length)
            if (!head && route.body.length > 0) {
                exchange.responseBody.write(route.body)
            }
            exchange.close()
        }
        server.executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()
        server.start()
    }

    String url(String path) {
        "http://${host}:${server.address.port}${path}"
    }

    String origin() {
        "http://${host}:${server.address.port}"
    }

    TestHttpServer text(String path, String body, int status = 200, Map<String, String> headers = [:], long delayMillis = 0) {
        bytes(path, body.getBytes(StandardCharsets.UTF_8), status, headers, delayMillis)
    }

    TestHttpServer bytes(String path, byte[] body, int status = 200, Map<String, String> headers = [:], long delayMillis = 0) {
        routes[path] = new Route(status: status, headers: headers, body: body, delayMillis: delayMillis)
        this
    }

    int hits(String path) {
        hits[path]?.get() ?: 0
    }

    @Override
    void close() {
        server.stop(0)
    }
}
