package dev.interview.concurrency.m11.ex3;

import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

// One immutable configuration snapshot (Exercise 11.3): the result of one reload. Every component is final (a record),
// the feature set is an unmodifiable copy, and the checksum is computed from the other components when the snapshot
// is built, so a reader can verify that every field it reads belongs to the same snapshot.
public record Config(long version, int poolMaxSize, Duration timeout, Set<String> features, long checksum) {

    public static final String POOL_MAX_SIZE = "pool.max-size";
    public static final String TIMEOUT_MS = "http.timeout-ms";
    public static final String FEATURES = "features";

    public Config {
        Objects.requireNonNull(timeout, "timeout");
        features = Set.copyOf(features);
        if (poolMaxSize < 1 || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("pool size and timeout must be positive");
        }
        if (checksum != checksumOf(version, poolMaxSize, timeout, features)) {
            throw new IllegalArgumentException("checksum does not match the fields");
        }
    }

    public static Config of(long version, int poolMaxSize, Duration timeout, Set<String> features) {
        Set<String> copy = Set.copyOf(features);
        return new Config(version, poolMaxSize, timeout, copy, checksumOf(version, poolMaxSize, timeout, copy));
    }

    // Parses the properties a reload reads; throws IllegalArgumentException (NumberFormatException included) if one is
    // missing or malformed, before any snapshot exists.
    public static Config parse(long version, Map<String, String> properties) {
        int poolMaxSize = Integer.parseInt(required(properties, POOL_MAX_SIZE));
        Duration timeout = Duration.ofMillis(Long.parseLong(required(properties, TIMEOUT_MS)));
        return of(version, poolMaxSize, timeout, featureSet(properties.getOrDefault(FEATURES, "")));
    }

    // True if the fields read now are the ones the checksum was computed from.
    public boolean isIntact() {
        return checksum == checksumOf(version, poolMaxSize, timeout, features);
    }

    private static long checksumOf(long version, int poolMaxSize, Duration timeout, Set<String> features) {
        long hash = version;
        hash = 31 * hash + poolMaxSize;
        hash = 31 * hash + timeout.toNanos();
        return 31 * hash + features.hashCode();
    }

    private static String required(Map<String, String> properties, String key) {
        String text = properties.get(key);
        if (text == null) {
            throw new IllegalArgumentException("missing property " + key);
        }
        return text.strip();
    }

    private static Set<String> featureSet(String text) {
        return Arrays.stream(text.split(","))
                .map(String::strip)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
