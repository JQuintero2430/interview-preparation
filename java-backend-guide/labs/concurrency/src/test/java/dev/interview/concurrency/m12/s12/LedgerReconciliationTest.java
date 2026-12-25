package dev.interview.concurrency.m12.s12;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class LedgerReconciliationTest {

    // More threads than cores, so that the scheduler preempts threads in the middle of a posting, and every thread
    // released by one barrier, so that they all post at the same time.
    static final int THREADS = Math.max(4, 2 * Runtime.getRuntime().availableProcessors());
    static final int POSTINGS_PER_THREAD = 2_000;
    static final List<String> ACCOUNTS = List.of("acct-1", "acct-2", "acct-3", "acct-4");

    @RepeatedTest(20)
    @DisplayName("M12 §12 · a barrier-aligned stress run of the merging ledger always reconciles")
    void mergingLedgerReconciles() throws InterruptedException {
        Journal journal = new Journal();
        Ledger ledger = new JournaledLedger(new MergingLedger(), journal);

        stress(ledger);

        long expectedPerAccount = (long) THREADS * POSTINGS_PER_THREAD / ACCOUNTS.size();
        assertThat(ledger.balances())
                .hasSize(ACCOUNTS.size())
                .allSatisfy((account, cents) -> assertThat(cents).isEqualTo(expectedPerAccount));
        assertThat(Reconciler.check(journal, ledger)).isEmpty();
    }

    @RepeatedTest(20)
    @DisplayName(
            "M12 §12 · the check-then-act ledger stays within its permitted set, and reconciliation names any loss")
    void checkThenActLedgerPermittedSet() throws InterruptedException {
        Journal journal = new Journal();
        Ledger ledger = new JournaledLedger(new CheckThenActLedger(), journal);

        stress(ledger);

        long expectedPerAccount = (long) THREADS * POSTINGS_PER_THREAD / ACCOUNTS.size();
        // Permitted: any balance from one posting up to all of them. Never asserted: that a posting is lost.
        assertThat(ledger.balances())
                .allSatisfy((account, cents) -> assertThat(cents).isBetween(1L, expectedPerAccount));
        List<Reconciler.Mismatch> mismatches = Reconciler.check(journal, ledger);
        assertThat(mismatches).allSatisfy(m -> {
            assertThat(m.expected()).isEqualTo(expectedPerAccount);
            assertThat(m.difference()).isPositive();
            assertThat(m.actual()).isEqualTo(ledger.balance(m.account()));
        });
        Set<String> shortAccounts = ledger.balances().entrySet().stream()
                .filter(e -> e.getValue() < expectedPerAccount)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        assertThat(mismatches)
                .extracting(Reconciler.Mismatch::account)
                .containsExactlyInAnyOrderElementsOf(shortAccounts);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §12 · journal sequence numbers are unique and dense under concurrent posting")
    void journalSequenceIsDense() throws InterruptedException {
        Journal journal = new Journal();
        Ledger ledger = new JournaledLedger(new MergingLedger(), journal);

        stress(ledger);

        long total = (long) THREADS * POSTINGS_PER_THREAD;
        assertThat(journal.entries())
                .extracting(Journal.Entry::sequence)
                .containsExactlyInAnyOrderElementsOf(
                        LongStream.rangeClosed(1, total).boxed().toList());
        assertThat(journal.entries()).extracting(Journal.Entry::thread).allMatch(name -> name.startsWith("worker-"));
    }

    @Test
    @DisplayName("M12 §12 · reconciliation reports the account, the expected and the actual balance of a lost posting")
    void reconcilerNamesTheLoss() {
        Journal journal = new Journal();
        Ledger ledger = new MergingLedger();
        Ledger journaled = new JournaledLedger(ledger, journal);
        journaled.post(new Posting("acct-1", 1_250));
        journaled.post(new Posting("acct-2", 300));
        journal.record(new Posting("acct-2", 45)); // journaled, never applied: the shape of a lost update

        assertThat(Reconciler.check(journal, ledger))
                .containsExactly(new Reconciler.Mismatch("acct-2", 345, 300))
                .first()
                .extracting(Reconciler.Mismatch::difference)
                .isEqualTo(45L);
    }

    @Test
    @DisplayName("M12 §12 · journal entries record the posting thread's name in sequence order")
    void journalRecordsThreadAndOrder() throws InterruptedException {
        Journal journal = new Journal();
        Thread first = Threads.startDaemon("batch-a", () -> journal.record(new Posting("acct-1", 10)));
        Threads.joinAll(Threads.DEFAULT_BOUND, first);
        Thread second = Threads.startDaemon("batch-b", () -> journal.record(new Posting("acct-1", 20)));
        Threads.joinAll(Threads.DEFAULT_BOUND, second);

        assertThat(journal.entries())
                .containsExactly(
                        new Journal.Entry(1, "batch-a", new Posting("acct-1", 10)),
                        new Journal.Entry(2, "batch-b", new Posting("acct-1", 20)));
    }

    static void stress(Ledger ledger) throws InterruptedException {
        AtomicInteger nextThread = new AtomicInteger();
        Threads.runConcurrently(THREADS, () -> {
            int offset = nextThread.getAndIncrement();
            for (int i = 0; i < POSTINGS_PER_THREAD; i++) {
                ledger.post(new Posting(ACCOUNTS.get((i + offset) % ACCOUNTS.size()), 1));
            }
        });
    }
}
