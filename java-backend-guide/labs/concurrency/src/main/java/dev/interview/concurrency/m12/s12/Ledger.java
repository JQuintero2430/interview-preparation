package dev.interview.concurrency.m12.s12;

import java.util.Map;

// M12 §12: the ledger the totals job reads. Two implementations contrast a compound action over thread-safe calls
// (CheckThenActLedger) with one atomic call (MergingLedger).
public interface Ledger {

    void post(Posting posting);

    long balance(String account);

    Map<String, Long> balances();
}
