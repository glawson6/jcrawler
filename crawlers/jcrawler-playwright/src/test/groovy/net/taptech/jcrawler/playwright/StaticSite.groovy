package net.taptech.jcrawler.playwright

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer

import java.nio.charset.StandardCharsets

/** A small JDK HttpServer site for the browser-backed specs. */
class StaticSite implements AutoCloseable {

    final HttpServer server
    final String url

    StaticSite() {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/", this.&handle)
        server.start()
        url = "http://127.0.0.1:${server.address.port}"
    }

    private void handle(HttpExchange ex) {
        String path = ex.requestURI.path
        switch (path) {
            case "/":
                html(ex, 200, '<html><head><title>Home</title></head><body><a href="/a">A</a> <a href="/b">B</a>' +
                        '<script>const l=document.createElement("a");l.href="/js-only";l.textContent="JS";document.body.appendChild(l);</script></body></html>')
                break
            case "/a": html(ex, 200, "<html><head><title>Page A</title></head><body><h1>A</h1></body></html>"); break
            case "/b": html(ex, 200, "<html><head><title>Page B</title></head><body><h1>B</h1></body></html>"); break
            case "/js-only": html(ex, 200, "<html><head><title>JS only</title></head><body><h1>JS</h1></body></html>"); break
            case "/cookie":
                ex.responseHeaders.add("Set-Cookie", "tracked=1; Path=/")
                html(ex, 200, "<html><head><title>Cookie</title></head><body>cookie</body></html>")
                break
            case "/echo-cookie":
                String cookie = ex.requestHeaders.getFirst("Cookie") ?: ""
                html(ex, 200, "<html><head><title>Echo</title></head><body><pre id=\"c\">${cookie}</pre></body></html>")
                break
            case "/500": html(ex, 500, "<html><body>boom</body></html>"); break
            case "/403": html(ex, 403, "<html><body>forbidden</body></html>"); break
            case "/download":
                byte[] body = new byte[1024]
                ex.responseHeaders.add("Content-Type", "application/octet-stream")
                ex.responseHeaders.add("Content-Disposition", "attachment; filename=file.bin")
                ex.sendResponseHeaders(200, body.length)
                ex.responseBody.withStream { it.write(body) }
                break
            case "/webdriver":
                html(ex, 200, '<html><head><title>WD</title></head><body><span id="wd"></span><span id="ua"></span>' +
                        '<script>document.getElementById("wd").textContent=String(navigator.webdriver);document.getElementById("ua").textContent=navigator.userAgent;</script></body></html>')
                break
            case "/slow":
                Thread.sleep(3000)
                html(ex, 200, "<html><head><title>Slow</title></head></html>")
                break
            default: html(ex, 404, "<html><body>missing</body></html>")
        }
    }

    private static void html(HttpExchange ex, int status, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.length)
        ex.responseBody.withStream { it.write(bytes) }
    }

    void close() {
        server.stop(0)
    }
}
