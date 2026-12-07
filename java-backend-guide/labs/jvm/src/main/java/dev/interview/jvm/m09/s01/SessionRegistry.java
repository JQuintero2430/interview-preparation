package dev.interview.jvm.m09.s01;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// A static map is a GC root's direct child: whatever it holds lives as long as the class, so an entry nobody removes
// is a leak even though the collector works perfectly.
public final class SessionRegistry {

    private static final Map<String, Object> SESSIONS = new ConcurrentHashMap<>();

    private SessionRegistry() {}

    public static void open(String id, Object session) {
        SESSIONS.put(id, session);
    }

    public static void close(String id) {
        SESSIONS.remove(id);
    }

    public static int openSessions() {
        return SESSIONS.size();
    }
}
