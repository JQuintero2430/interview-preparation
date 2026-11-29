package dev.interview.javalanguage.m07.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The /slow handler waits on a latch that only the test (or @AfterEach) releases, so the outcome never
// depends on how fast the machine is. Only the exception type is asserted, never how long the call took.
class HttpClientTimeoutTest {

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
    @DisplayName("M07 §8 · a request timeout fails with HttpTimeoutException")
    void requestTimeout_throwsHttpTimeoutException() {
        var request = HttpRequest.newBuilder(server.uri("/slow"))
                .timeout(Duration.ofMillis(300))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThatThrownBy(() -> client.send(request, BodyHandlers.ofString()))
                    .isExactlyInstanceOf(HttpTimeoutException.class)
                    .hasMessage("request timed out");
        }
    }

    @Test
    @DisplayName("M07 §8 · with sendAsync the same timeout completes the future exceptionally")
    void requestTimeout_completesFutureExceptionally() {
        var request = HttpRequest.newBuilder(server.uri("/slow"))
                .timeout(Duration.ofMillis(300))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> future = client.sendAsync(request, BodyHandlers.ofString());

            assertThatThrownBy(future::join)
                    .isInstanceOf(CompletionException.class)
                    .hasCauseExactlyInstanceOf(HttpTimeoutException.class);
        }
    }

    @Test
    @DisplayName("M07 §8 · connectTimeout does not bound a request that waits for its response")
    void connectTimeout_doesNotBoundTheResponseWait() throws Exception {
        var request = HttpRequest.newBuilder(server.uri("/slow")).build();
        try (HttpClient client =
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(200)).build()) {
            CompletableFuture<HttpResponse<String>> future = client.sendAsync(request, BodyHandlers.ofString());

            assertThatThrownBy(() -> future.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            assertThat(future).isNotDone();

            server.releaseSlow();
            assertThat(future.get(10, TimeUnit.SECONDS).body()).isEqualTo("late");
        }
    }

    @Test
    @DisplayName("M07 §8 · HttpConnectTimeoutException is a subclass of HttpTimeoutException")
    void connectTimeoutException_isAnHttpTimeoutException() {
        assertThat(HttpTimeoutException.class).isAssignableFrom(HttpConnectTimeoutException.class);
        assertThat(java.io.IOException.class).isAssignableFrom(HttpTimeoutException.class);
    }

    @Test
    @DisplayName("M07 §8 · catching HttpConnectTimeoutException after HttpTimeoutException does not compile")
    void catchOrder_subclassAfterSuperclassIsAnError() {
        String source = """
                import java.net.http.*;
                class X {
                    void call(HttpClient client, HttpRequest request) throws Exception {
                        try {
                            client.send(request, HttpResponse.BodyHandlers.ofString());
                        } catch (HttpTimeoutException e) {
                            throw e;
                        } catch (HttpConnectTimeoutException e) {
                            throw e;
                        }
                    }
                }
                """;

        InMemoryCompiler.Result result = InMemoryCompiler.compile(Map.of("X", source), "--release", "25");

        assertThat(result.success()).isFalse();
        assertThat(result.errorCodes()).containsExactly("compiler.err.except.already.caught");
    }
}
