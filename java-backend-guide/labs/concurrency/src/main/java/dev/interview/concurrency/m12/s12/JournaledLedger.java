package dev.interview.concurrency.m12.s12;

import java.util.Map;

// M12 §12: a Decorator that writes every posting to the journal before the ledger sees it, so the reconciliation
// compares the ledger with an independent record instead of with itself.
public final class JournaledLedger implements Ledger {

    private final Ledger delegate;
    private final Journal journal;

    public JournaledLedger(Ledger delegate, Journal journal) {
        this.delegate = delegate;
        this.journal = journal;
    }

    @Override
    public void post(Posting posting) {
        journal.record(posting);
        delegate.post(posting);
    }

    @Override
    public long balance(String account) {
        return delegate.balance(account);
    }

    @Override
    public Map<String, Long> balances() {
        return delegate.balances();
    }
}
