package dev.interview.concurrency.m11.ex3;

import java.util.Map;

// Exercise 11.3's configuration reload: copy-on-write publication of an immutable Config through one volatile field
// (M11 §9, §10). Readers never lock: one volatile read returns a complete snapshot. Reloads are serialized by a private
// lock, so the read of the current version and the write of the next one cannot interleave with another reload. A
// reload that fails to parse throws before the field is written, and readers keep the previous snapshot.
public final class ConfigHolder {

    private final Object reloadLock = new Object();
    private volatile Config current;

    public ConfigHolder(Map<String, String> initialProperties) {
        current = Config.parse(1, initialProperties);
    }

    // Read once per unit of work and keep the result: two calls may return two different snapshots.
    public Config current() {
        return current;
    }

    public Config reload(Map<String, String> properties) {
        synchronized (reloadLock) {
            Config next = Config.parse(current.version() + 1, properties); // throws on bad input: nothing changes
            current = next; // the volatile write that publishes the complete snapshot
            return next;
        }
    }
}
