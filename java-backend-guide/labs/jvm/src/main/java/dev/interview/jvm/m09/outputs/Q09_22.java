package dev.interview.jvm.m09.outputs;

import java.lang.management.ManagementFactory;
import java.lang.ref.SoftReference;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

// Q09.22: the thumbnail cache under review (SoftThumbnailCache) and its bounded replacement. The main requests 300
// different 256 KiB thumbnails once each, asks for one collection, and prints what the cache still holds. With the
// argument "pressure" it then allocates a 64 MiB array that does not fit beside the cache.
public final class Q09_22 {

    static final int THUMBNAIL_BYTES = 256 * 1024;
    static final int REQUESTS = 300;
    static final int BOUNDED_CAPACITY = 32;

    private Q09_22() {}

    public interface ThumbnailCache {
        byte[] get(String key);

        int entries();

        int thumbnailsHeld();
    }

    // The code under review: "the JVM frees the thumbnails when memory is tight".
    public static final class SoftThumbnailCache implements ThumbnailCache {

        private final Map<String, SoftReference<byte[]>> cache = new HashMap<>();
        private final Function<String, byte[]> loader;

        public SoftThumbnailCache(Function<String, byte[]> loader) {
            this.loader = loader;
        }

        @Override
        public byte[] get(String key) {
            SoftReference<byte[]> ref = cache.get(key);
            byte[] thumbnail = ref == null ? null : ref.get();
            if (thumbnail == null) {
                thumbnail = loader.apply(key);
                cache.put(key, new SoftReference<>(thumbnail));
            }
            return thumbnail;
        }

        @Override
        public int entries() {
            return cache.size();
        }

        @Override
        public int thumbnailsHeld() {
            return (int)
                    cache.values().stream().filter(ref -> !ref.refersTo(null)).count();
        }
    }

    // The replacement: a bound the team chooses, least recently used entry evicted first.
    public static final class BoundedThumbnailCache implements ThumbnailCache {

        private final Map<String, byte[]> cache;
        private final Function<String, byte[]> loader;

        public BoundedThumbnailCache(int capacity, Function<String, byte[]> loader) {
            this.loader = loader;
            this.cache = new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > capacity;
                }
            };
        }

        @Override
        public byte[] get(String key) {
            return cache.computeIfAbsent(key, loader);
        }

        @Override
        public int entries() {
            return cache.size();
        }

        @Override
        public int thumbnailsHeld() {
            return cache.size();
        }
    }

    public static void main(String[] args) {
        Function<String, byte[]> loader = key -> new byte[THUMBNAIL_BYTES];
        ThumbnailCache cache = args[0].equals("soft")
                ? new SoftThumbnailCache(loader)
                : new BoundedThumbnailCache(BOUNDED_CAPACITY, loader);
        for (int i = 0; i < REQUESTS; i++) {
            cache.get("thumbnail-" + i);
        }
        System.gc();
        report(cache);
        if (args.length > 1 && args[1].equals("pressure")) {
            byte[] report = new byte[64 * 1024 * 1024];
            System.out.println("allocated " + report.length / (1024 * 1024) + " MB");
            report(cache);
        }
    }

    private static void report(ThumbnailCache cache) {
        long usedMb = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / (1024 * 1024);
        System.out.println("entries: " + cache.entries() + ", thumbnails held: " + cache.thumbnailsHeld()
                + ", heap used: " + usedMb + " MB");
    }
}
