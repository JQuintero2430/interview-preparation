package dev.interview.jvm.m10.ex3;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

// A bounded map of open sessions that evicts the least recently used one (a LinkedHashMap in access order with
// removeEldestEntry) and closes what it evicts, so the evicted session's listener leaves the feed in the same step.
// Synchronized, because LinkedHashMap is not thread-safe and in access order even get() changes it.
final class RecentSessions {

    private final Map<Long, OpenSession> sessions;

    RecentSessions(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive, got " + capacity);
        }
        this.sessions = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, OpenSession> eldest) {
                boolean full = size() > capacity;
                if (full) {
                    eldest.getValue().close();
                }
                return full;
            }
        };
    }

    synchronized void put(OpenSession open) {
        Optional.ofNullable(sessions.put(open.session().requestId(), open)).ifPresent(OpenSession::close);
    }

    synchronized Optional<RequestSession> get(long requestId) {
        return Optional.ofNullable(sessions.get(requestId)).map(OpenSession::session);
    }

    synchronized int size() {
        return sessions.size();
    }
}
