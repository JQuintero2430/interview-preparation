package dev.interview.javalanguage.m07.s08;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PartnerStatusClientTest {

    private static final Duration REQUEST_TIMEOUT = Duration.ofMillis(500);

    private LoopbackServer server;
    private HttpClient http;
    private PartnerStatusClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = LoopbackServer.start();
        http = PartnerStatusClient.newSharedClient(Duration.ofSeconds(2));
        client = new PartnerStatusClient(http, REQUEST_TIMEOUT);
    }

    @AfterEach
    void tearDown() {
        http.close();
        server.close();
    }

    @Test
    @DisplayName("M07 §8 · fetch returns the status and body of a partner that answers")
    void fetch_answered() throws Exception {
        URI uri = server.uri("/status");

        assertThat(client.fetch(uri)).isEqualTo(new StatusProbe.Answered(uri, 200, "OK"));
    }

    @Test
    @DisplayName("M07 §8 · the shared client follows redirects (Redirect.NORMAL)")
    void fetch_followsRedirect() throws Exception {
        URI uri = server.uri("/moved");

        assertThat(client.fetch(uri)).isEqualTo(new StatusProbe.Answered(uri, 200, "OK"));
    }

    @Test
    @DisplayName("M07 §8 · a partner that never answers becomes Failed(HttpTimeoutException), not a stuck thread")
    void fetch_timesOut() throws Exception {
        URI uri = server.uri("/slow");

        assertThat(client.fetch(uri)).isEqualTo(new StatusProbe.Failed(uri, "HttpTimeoutException"));
    }

    @Test
    @DisplayName("M07 §8 · fetchAll runs the calls concurrently and keeps the input order")
    void fetchAll_mixesOutcomesInInputOrder() throws Exception {
        URI ok = server.uri("/status");
        URI slow = server.uri("/slow");
        URI missing = server.uri("/missing");
        URI refused = LoopbackServer.closedPort();

        List<StatusProbe> probes =
                client.fetchAll(List.of(ok, slow, missing, refused)).get(10, TimeUnit.SECONDS);

        assertThat(probes)
                .containsExactly(
                        new StatusProbe.Answered(ok, 200, "OK"),
                        new StatusProbe.Failed(slow, "HttpTimeoutException"),
                        new StatusProbe.Answered(missing, 404, "no such partner"),
                        new StatusProbe.Failed(refused, "ConnectException"));
    }

    @Test
    @DisplayName("M07 §8 · the legacy HttpURLConnection client gives the same answers when its timeouts are set")
    void legacyClient_agrees() throws Exception {
        var legacy = new LegacyStatusClient(2_000, (int) REQUEST_TIMEOUT.toMillis());
        URI ok = server.uri("/status");
        URI missing = server.uri("/missing");
        URI slow = server.uri("/slow");

        assertThat(legacy.fetch(ok)).isEqualTo(client.fetch(ok));
        assertThat(legacy.fetch(missing)).isEqualTo(client.fetch(missing));
        assertThat(legacy.fetch(slow)).isEqualTo(new StatusProbe.Failed(slow, "SocketTimeoutException"));
    }
}
