package dev.interview.javalanguage.m07.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// java.net.http.HttpClient against a loopback com.sun.net.httpserver.HttpServer (HTTP/1.1 only).
class HttpClientBasicsTest {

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
    @DisplayName("M07 §8 · java.net.http and jdk.httpserver are in the boot layer of a class-path test JVM")
    void httpModules_areResolvedOnTheClassPath() {
        assertThat(ModuleLayer.boot().findModule("java.net.http")).isPresent();
        assertThat(ModuleLayer.boot().findModule("jdk.httpserver")).isPresent();
        assertThat(HttpClient.class.getModule().getName()).isEqualTo("java.net.http");
    }

    @Test
    @DisplayName("M07 §8 · HttpClient sends a GET to a loopback server and reads the body")
    void send_readsStatusAndBody() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response =
                    client.send(HttpRequest.newBuilder(server.uri("/status")).build(), BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("OK");
        }
    }

    @Test
    @DisplayName("M07 §8 · a 404 is a normal response, not an exception")
    void send_returnsErrorStatusAsResponse() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response =
                    client.send(HttpRequest.newBuilder(server.uri("/missing")).build(), BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(response.body()).isEqualTo("no such partner");
        }
    }

    @Test
    @DisplayName("M07 §8 · defaults: prefer HTTP/2, redirects NEVER, no connect timeout, no exposed executor")
    void newHttpClient_defaults() {
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.version()).isEqualTo(HttpClient.Version.HTTP_2);
            assertThat(client.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
            assertThat(client.connectTimeout()).isEmpty();
            assertThat(client.executor()).isEmpty();
        }
    }

    @Test
    @DisplayName("M07 §8 · over cleartext the client asks for an h2c upgrade and falls back to HTTP/1.1")
    void http2Preference_upgradesOrFallsBack() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response =
                    client.send(HttpRequest.newBuilder(server.uri("/status")).build(), BodyHandlers.ofString());

            assertThat(response.version()).isEqualTo(HttpClient.Version.HTTP_1_1);
            assertThat(server.lastRequestHeaders())
                    .containsEntry("Upgrade", List.of("h2c"))
                    .containsKey("Http2-settings");
            assertThat(server.lastRequestHeaders().get("User-agent"))
                    .singleElement()
                    .asString()
                    .startsWith("Java-http-client/");
        }
    }

    @Test
    @DisplayName("M07 §8 · Version.HTTP_1_1 on the builder sends no upgrade request")
    void http11Version_sendsNoUpgrade() throws Exception {
        try (HttpClient client =
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            client.send(HttpRequest.newBuilder(server.uri("/status")).build(), BodyHandlers.ofString());

            assertThat(server.lastRequestHeaders()).doesNotContainKey("Upgrade");
        }
    }

    @Test
    @DisplayName("M07 §8 · the default redirect policy does not follow a 302")
    void defaultRedirectPolicy_returnsThe302() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response =
                    client.send(HttpRequest.newBuilder(server.uri("/moved")).build(), BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(302);
            assertThat(response.headers().firstValue("Location")).hasValue("/status");
        }
    }

    @Test
    @DisplayName("M07 §8 · Redirect.NORMAL follows the 302 and keeps it as the previous response")
    void normalRedirectPolicy_followsThe302() throws Exception {
        try (HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()) {
            HttpResponse<String> response =
                    client.send(HttpRequest.newBuilder(server.uri("/moved")).build(), BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.uri()).isEqualTo(server.uri("/status"));
            assertThat(response.previousResponse())
                    .hasValueSatisfying(
                            previous -> assertThat(previous.statusCode()).isEqualTo(302));
        }
    }

    @Test
    @DisplayName("M07 §8 · HttpURLConnection follows redirects by default; HttpClient does not")
    void httpUrlConnection_followsRedirectsByDefault() throws Exception {
        var connection = (HttpURLConnection) server.uri("/moved").toURL().openConnection();

        assertThat(connection.getInstanceFollowRedirects()).isTrue();
        assertThat(connection.getResponseCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("M07 §8 · HttpURLConnection timeouts are 0 (wait forever) unless set")
    void httpUrlConnection_timeoutsDefaultToZero() throws Exception {
        var connection = (HttpURLConnection) server.uri("/status").toURL().openConnection();

        assertThat(connection.getConnectTimeout()).isZero();
        assertThat(connection.getReadTimeout()).isZero();
    }

    @Test
    @DisplayName("M07 §8 · sendAsync completes the future with the response")
    void sendAsync_completesWithResponse() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            String body = client.sendAsync(
                            HttpRequest.newBuilder(server.uri("/status")).build(), BodyHandlers.ofString())
                    .thenApply(HttpResponse::body)
                    .get(10, TimeUnit.SECONDS);

            assertThat(body).isEqualTo("OK");
        }
    }

    @Test
    @DisplayName("M07 §8 · sendAsync runs its tasks on the executor given to the builder")
    void sendAsync_usesTheBuilderExecutor() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        AtomicInteger tasks = new AtomicInteger();
        try (HttpClient client = HttpClient.newBuilder()
                .executor(task -> {
                    tasks.incrementAndGet();
                    pool.execute(task);
                })
                .build()) {
            client.sendAsync(HttpRequest.newBuilder(server.uri("/status")).build(), BodyHandlers.ofString())
                    .get(10, TimeUnit.SECONDS);

            assertThat(client.executor()).isPresent();
            assertThat(tasks.get()).isPositive();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("M07 §8 · a refused connection: send throws ConnectException, sendAsync completes exceptionally")
    void refusedConnection_failsBothWays() throws Exception {
        var request = HttpRequest.newBuilder(LoopbackServer.closedPort()).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThatThrownBy(() -> client.send(request, BodyHandlers.ofString()))
                    .isInstanceOf(ConnectException.class);
            assertThatThrownBy(() ->
                            client.sendAsync(request, BodyHandlers.ofString()).join())
                    .isInstanceOf(CompletionException.class)
                    .hasCauseInstanceOf(ConnectException.class);
        }
    }

    @Test
    @DisplayName(
            "M07 §8 · HttpClient.Builder has connectTimeout but no request timeout; HttpRequest.Builder has timeout")
    void requestTimeout_existsOnlyPerRequest() {
        assertThat(methodNames(HttpClient.Builder.class))
                .contains("connectTimeout")
                .doesNotContain("timeout");
        assertThat(methodNames(HttpRequest.Builder.class)).contains("timeout");
    }

    private static List<String> methodNames(Class<?> type) {
        return Arrays.stream(type.getMethods())
                .map(java.lang.reflect.Method::getName)
                .toList();
    }
}
