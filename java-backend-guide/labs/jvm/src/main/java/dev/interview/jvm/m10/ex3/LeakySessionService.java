package dev.interview.jvm.m10.ex3;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// The service as shipped. Each request opens a session, subscribes it to price updates and keeps it by request id.
// Nothing ever removes either reference: the Subscription that would remove the listener is dropped, and the map only
// grows. Every session ever opened therefore stays reachable twice, from the map and from the feed.
public final class LeakySessionService implements SessionService {

    private final PriceFeed feed;
    private final int cartBytes;
    private final Map<Long, RequestSession> sessions = new ConcurrentHashMap<>();

    public LeakySessionService(PriceFeed feed, int cartBytes) {
        this.feed = feed;
        this.cartBytes = cartBytes;
    }

    @Override
    public void handle(long requestId) {
        RequestSession session = new RequestSession(requestId, cartBytes);
        feed.subscribe(new RepriceListener(session)); // the handle that would unsubscribe is dropped here
        sessions.put(requestId, session);
    }

    @Override
    public int openSessions() {
        return sessions.size();
    }
}
