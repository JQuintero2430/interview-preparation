package dev.interview.javalanguage.m07.s08;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// A JDK HttpServer on the loopback address and an ephemeral port. It speaks HTTP/1.1 only.
// /status → 200 "OK"; /moved → 302 to /status; /missing → 404; /slow → waits until release() or close().
final class LoopbackServer implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService handlers = Executors.newCachedThreadPool();
    private final CountDownLatch slowGate = new CountDownLatch(1);
    private final Map<String, List<String>> lastHeaders = new ConcurrentHashMap<>();

    private LoopbackServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(handlers);
        server.createContext("/status", exchange -> reply(exchange, 200, "OK"));
        server.createContext("/missing", exchange -> reply(exchange, 404, "no such partner"));
        server.createContext("/moved", this::redirect);
        server.createContext("/slow", this::slow);
        server.start();
    }

    static LoopbackServer start() throws IOException {
        return new LoopbackServer();
    }

    URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    // A port that was free a moment ago and has nobody listening on it now.
    static URI closedPort() throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/status");
        }
    }

    void releaseSlow() {
        slowGate.countDown();
    }

    Map<String, List<String>> lastRequestHeaders() {
        return Map.copyOf(lastHeaders);
    }

    @Override
    public void close() {
        slowGate.countDown();
        server.stop(0);
        handlers.shutdownNow();
    }

    private void redirect(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Location", "/status");
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private void slow(HttpExchange exchange) throws IOException {
        try {
            slowGate.await();
            reply(exchange, 200, "late");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            exchange.close();
        }
    }

    private void reply(HttpExchange exchange, int status, String body) throws IOException {
        lastHeaders.clear();
        lastHeaders.putAll(exchange.getRequestHeaders());
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
