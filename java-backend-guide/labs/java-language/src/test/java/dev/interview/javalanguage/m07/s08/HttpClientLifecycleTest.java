package dev.interview.javalanguage.m07.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Resources owned by one client. The thread name "HttpClient-<id>-SelectorManager" is the JDK 25
// implementation (jdk.internal.net.http.HttpClientImpl), not API.
class HttpClientLifecycleTest {

    private LoopbackServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = LoopbackServer.start();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    @DisplayName("M07 §8 · each new client starts its own selector thread, and close() ends it")
    void eachClient_ownsASelectorThread() throws Exception {
        Set<Thread> before = selectorThreads();
        HttpClient client = HttpClient.newHttpClient();
        Set<Thread> started = selectorThreads();
        started.removeAll(before);

        assertThat(started)
                .singleElement()
                .satisfies(thread -> assertThat(thread.getName()).matches("HttpClient-\\d+-SelectorManager"));

        client.send(HttpRequest.newBuilder(server.uri("/status")).build(), BodyHandlers.ofString());
        client.close();
        Thread selector = started.iterator().next();
        selector.join(10_000);

        assertThat(client.isTerminated()).isTrue();
        assertThat(selector.isAlive()).isFalse();
    }

    @Test
    @DisplayName("M07 §8 · a closed client rejects new requests with IOException")
    void closedClient_rejectsRequests() {
        HttpClient client = HttpClient.newHttpClient();
        client.close();

        assertThatThrownBy(() -> client.send(
                        HttpRequest.newBuilder(server.uri("/status")).build(), BodyHandlers.ofString()))
                .isExactlyInstanceOf(IOException.class)
                .hasMessage("closed");
    }

    @Test
    @DisplayName("M07 §8 · HttpClient is AutoCloseable since Java 21")
    void httpClient_isAutoCloseable() {
        assertThat(AutoCloseable.class).isAssignableFrom(HttpClient.class);
    }

    private static Set<Thread> selectorThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().endsWith("-SelectorManager"))
                .collect(Collectors.toSet());
    }
}
