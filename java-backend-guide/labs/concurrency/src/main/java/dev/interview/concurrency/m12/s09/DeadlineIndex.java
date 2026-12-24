package dev.interview.concurrency.m12.s09;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListSet;

// M12 §9: sessions ordered by expiry time, shared by the request threads that add them and by several sweeper
// threads that remove the expired ones. A ConcurrentSkipListSet keeps the order without a lock, headSet gives a live
// view of the entries due so far, and remove(entry) succeeds for exactly one caller, so two sweepers never both
// claim the same session.
public final class DeadlineIndex {

    private final ConcurrentSkipListSet<Deadline> deadlines = new ConcurrentSkipListSet<>(Deadline.ORDER);

    public void track(String sessionId, long dueAtMillis) {
        deadlines.add(new Deadline(dueAtMillis, sessionId));
    }

    // Removes and returns the ids due at or before nowMillis, earliest first. "" is the smallest id, so every entry
    // due at nowMillis + 1 sorts after the bound and the exclusive head set holds exactly the entries due by now.
    public List<String> pollExpired(long nowMillis) {
        List<String> expired = new ArrayList<>();
        for (Deadline due : deadlines.headSet(new Deadline(nowMillis + 1, ""))) {
            if (deadlines.remove(due)) { // false: another sweeper claimed it first
                expired.add(due.id());
            }
        }
        return expired;
    }

    public int trackedCount() {
        return deadlines.size();
    }
}
