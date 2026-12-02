package net.taptech.jcrawler.playwright

import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A minimal upstream HTTP proxy for tests: records the Proxy-Authorization header of every request, answers
 * CONNECT with 200 and then echoes bytes (or tunnels to the target when {@code tunnel} is set), and serves
 * absolute-URI GET requests by fetching the target over plain HTTP.
 */
class StubUpstreamProxy implements AutoCloseable {

    final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    final List<String> authorizations = new CopyOnWriteArrayList<>()
    final List<String> requestLines = new CopyOnWriteArrayList<>()
    final boolean tunnel
    private volatile boolean closed
    private final Thread acceptor

    StubUpstreamProxy(boolean tunnel = false) {
        this.tunnel = tunnel
        acceptor = Thread.ofVirtual().start {
            while (!closed) {
                Socket s
                try { s = server.accept() } catch (IOException e) { return }
                Thread.ofVirtual().start { try { handle(s) } catch (IOException ignored) { } finally { try { s.close() } catch (IOException ignored) { } } }
            }
        }
    }

    int port() { server.localPort }

    String url(String userInfo = null) { "http://${userInfo ? userInfo + '@' : ''}127.0.0.1:${port()}" }

    private void handle(Socket s) {
        InputStream input = s.inputStream
        String head = readHead(input)
        if (head == null) return
        List<String> lines = head.split("\r\n") as List
        requestLines << lines[0]
        authorizations << (lines.find { it.toLowerCase().startsWith("proxy-authorization:") }?.split(":", 2)?.getAt(1)?.trim() ?: "")
        OutputStream out = s.outputStream
        if (lines[0].startsWith("CONNECT ")) {
            String hostPort = lines[0].split(" ")[1]
            out.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1)); out.flush()
            if (tunnel) {
                String[] hp = hostPort.split(":")
                Socket target = new Socket(hp[0], hp[1] as int)
                Thread t = Thread.ofVirtual().start { pipe(target.inputStream, out) }
                pipe(input, target.outputStream); t.join(); target.close()
            } else {
                pipe(input, out)   // echo
            }
            return
        }
        // absolute-URI request: fetch the target over plain HTTP, forward the response, close
        String[] parts = lines[0].split(" ")
        URI target = URI.create(parts[1])
        Socket origin = new Socket(target.host, target.port > 0 ? target.port : 80)
        StringBuilder req = new StringBuilder("${parts[0]} ${target.rawPath ?: '/'}${target.rawQuery ? '?' + target.rawQuery : ''} HTTP/1.1\r\n")
        lines.drop(1).findAll { it && !it.toLowerCase().startsWith("proxy-") && !it.toLowerCase().startsWith("connection:") }.each { req.append(it).append("\r\n") }
        req.append("Connection: close\r\n\r\n")
        origin.outputStream.write(req.toString().getBytes(StandardCharsets.ISO_8859_1)); origin.outputStream.flush()
        pipe(origin.inputStream, out)
        origin.close()
    }

    private static String readHead(InputStream input) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream()
        int b
        while ((b = input.read()) >= 0) {
            buf.write(b)
            byte[] a = buf.toByteArray()
            int n = a.length
            if (n >= 4 && a[n - 4] == 13 && a[n - 3] == 10 && a[n - 2] == 13 && a[n - 1] == 10) return new String(a, StandardCharsets.ISO_8859_1)
        }
        return buf.size() == 0 ? null : new String(buf.toByteArray(), StandardCharsets.ISO_8859_1)
    }

    private static void pipe(InputStream input, OutputStream out) {
        byte[] buf = new byte[8192]
        int n
        try {
            while ((n = input.read(buf)) >= 0) { out.write(buf, 0, n); out.flush() }
        } catch (IOException ignored) { }
    }

    void close() {
        closed = true
        server.close()
    }
}
