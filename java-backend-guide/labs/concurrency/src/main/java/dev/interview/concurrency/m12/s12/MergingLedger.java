package dev.interview.concurrency.m12.s12;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// M12 §12, the fix: merge reads, adds and writes the balance as one atomic action on the key's bin (§8).
public final class MergingLedger implements Ledger {

    private final Map<String, Long> balances = new ConcurrentHashMap<>();

    @Override
    public void post(Posting posting) {
        balances.merge(posting.account(), posting.cents(), Long::sum);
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
