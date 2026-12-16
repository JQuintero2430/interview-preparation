package dev.interview.jvm.m10.ex3;

import java.util.Optional;

// The fix, one change per leaking reference. The session's subscription now belongs to its cache entry and is closed
// when the entry leaves the cache, and the cache keeps at most `capacity` sessions, evicting the least recently used.
// The working set is bounded by construction: capacity sessions and capacity listeners, whatever the traffic.
public final class FixedSessionService implements SessionService {

    private final PriceFeed feed;
    private final int cartBytes;
    private final RecentSessions sessions;

    public FixedSessionService(PriceFeed feed, int cartBytes, int capacity) {
        this.feed = feed;
        this.cartBytes = cartBytes;
        this.sessions = new RecentSessions(capacity);
    }

    @Override
    public void handle(long requestId) {
        RequestSession session = new RequestSession(requestId, cartBytes);
        sessions.put(new OpenSession(session, feed.subscribe(new RepriceListener(session))));
    }

    @Override
    public int openSessions() {
        return sessions.size();
    }

    // A recent session, if it is still cached (a later request of the same checkout would read it here).
    public Optional<RequestSession> session(long requestId) {
        return sessions.get(requestId);
    }
}
