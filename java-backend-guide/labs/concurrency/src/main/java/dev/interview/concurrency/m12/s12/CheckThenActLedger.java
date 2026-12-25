package dev.interview.concurrency.m12.s12;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// M12 §12, broken on purpose: every call on the map is thread-safe, but get-then-put is two calls, so two threads
// can read the same old balance and the second put overwrites the first. No exception, no corrupted map: only a
// balance that is a few cents short, sometimes.
public final class CheckThenActLedger implements Ledger {

    private final Map<String, Long> balances = new ConcurrentHashMap<>();

    @Override
    public void post(Posting posting) {
        Long old = balances.get(posting.account());
        long updated = (old == null ? 0 : old) + posting.cents();
        balances.put(posting.account(), updated);
    }

    @Override
    public long balance(String account) {
        return balances.getOrDefault(account, 0L);
    }

    @Override
    public Map<String, Long> balances() {
        return Map.copyOf(balances);
    }
}
