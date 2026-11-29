package dev.interview.javalanguage.m07.s08;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

// Polls partner status endpoints. The HttpClient is shared (one per application) and every request
// carries its own timeout, because the client's connectTimeout does not bound the wait for a response.
public final class PartnerStatusClient {

    private final HttpClient client;
    private final Duration requestTimeout;

    public PartnerStatusClient(HttpClient client, Duration requestTimeout) {
        this.client = Objects.requireNonNull(client);
        this.requestTimeout = Objects.requireNonNull(requestTimeout);
    }

    public static HttpClient newSharedClient(Duration connectTimeout) {
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public StatusProbe fetch(URI uri) throws InterruptedException {
        try {
            return answered(uri, client.send(request(uri), BodyHandlers.ofString()));
        } catch (IOException e) {
            return failed(uri, e);
        }
    }

    public CompletableFuture<List<StatusProbe>> fetchAll(List<URI> uris) {
        List<CompletableFuture<StatusProbe>> calls =
                uris.stream().map(this::fetchAsync).toList();
        return CompletableFuture.allOf(calls.toArray(new CompletableFuture<?>[0]))
                .thenApply(done -> calls.stream().map(CompletableFuture::join).toList());
    }

    private CompletableFuture<StatusProbe> fetchAsync(URI uri) {
        return client.sendAsync(request(uri), BodyHandlers.ofString())
                .thenApply(response -> answered(uri, response))
                .exceptionally(error -> failed(uri, error));
    }

    private HttpRequest request(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(requestTimeout).GET().build();
    }

    private static StatusProbe answered(URI uri, HttpResponse<String> response) {
        return new StatusProbe.Answered(uri, response.statusCode(), response.body());
    }

    private static StatusProbe failed(URI uri, Throwable error) {
        Throwable cause =
                error instanceof CompletionException wrapped && wrapped.getCause() != null ? wrapped.getCause() : error;
        return new StatusProbe.Failed(uri, cause.getClass().getSimpleName());
    }
}
