package dev.interview.javalanguage.m07.s08;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

// Java 8 style: one HttpURLConnection per request, blocking only. Both timeouts default to 0 (wait
// forever), so they must be set on every connection.
public final class LegacyStatusClient {

    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;

    public LegacyStatusClient(int connectTimeoutMillis, int readTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    public StatusProbe fetch(URI uri) {
        try {
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            int status = connection.getResponseCode();
            return new StatusProbe.Answered(uri, status, body(connection, status));
        } catch (IOException e) {
            return new StatusProbe.Failed(uri, e.getClass().getSimpleName());
        }
    }

    // For a status of 400 or more, getInputStream() throws; the body is on the error stream instead.
    private static String body(HttpURLConnection connection, int status) throws IOException {
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) {
            return "";
        }
        try (stream) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
