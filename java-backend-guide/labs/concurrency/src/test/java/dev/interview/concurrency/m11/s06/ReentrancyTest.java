package dev.interview.concurrency.m11.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ReentrancyTest {

    @Test
    @DisplayName("M11 §6 · a thread re-enters a monitor it holds")
    void thread_reentersAMonitorItHolds() throws InterruptedException {
        AuditedAccount account = new AuditedAccount();
        List<Boolean> holds = new ArrayList<>();

        // On its own thread with a bound, so a missing reentrancy would fail the test instead of hanging it.
        Workers.runAndAssertFinishes("m11-s06-reentrant", () -> {
            holds.add(Thread.holdsLock(account));
            synchronized (account) {
                holds.add(Thread.holdsLock(account));
                account.deposit(100); // AuditedAccount.deposit, then Account.deposit: two more entries
                holds.add(Thread.holdsLock(account));
            }
            holds.add(Thread.holdsLock(account));
        });

        assertThat(holds).containsExactly(false, true, true, false);
        assertThat(account.balance()).isEqualTo(100);
        assertThat(account.audit()).containsExactly("deposit 100");
    }

    @Test
    @DisplayName("M11 §6 · the monitor is released when the block throws")
    void monitor_isReleasedWhenTheMethodThrows() throws InterruptedException {
        Account account = new Account();
        account.deposit(50);

        assertThatThrownBy(() -> account.withdraw(80))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("insufficient funds: balance 50, requested 80");

        assertThat(Thread.holdsLock(account)).isFalse();
        Workers.runAndAssertFinishes("m11-s06-after-throw", () -> account.deposit(10));
        assertThat(account.balance()).isEqualTo(60);
    }

    @Test
    @DisplayName("M11 §6 · synchronized(null) throws NullPointerException")
    void synchronizedOnNull_throwsNullPointerException() {
        Account missing = lookUp("unknown-id");

        assertThatThrownBy(() -> {
                    synchronized (missing) {
                        missing.deposit(1);
                    }
                })
                .isInstanceOf(NullPointerException.class);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §6 · transfers between two accounts under their monitors never create or lose money")
    void transfers_keepTheTotal() throws InterruptedException {
        Account checking = new Account();
        Account savings = new Account();
        checking.deposit(1_000_000);
        CountDownLatch go = new CountDownLatch(1);

        // Every transfer goes the same way, checking to savings, so the two monitors are always taken in the same
        // order: opposite transfers could deadlock (lock ordering is module 12's).
        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            workers.add(Workers.start("m11-s06-transfer-" + t, () -> {
                awaitQuietly(go);
                for (int i = 0; i < 5_000; i++) {
                    checking.transferTo(savings, 1);
                }
            }));
        }
        go.countDown();
        for (Thread worker : workers) {
            Workers.assertFinishes(worker);
        }

        assertThat(checking.balance()).isEqualTo(980_000);
        assertThat(savings.balance()).isEqualTo(20_000);
    }

    private static Account lookUp(String id) {
        return id.isEmpty() ? new Account() : null; // stands for a lookup that found nothing
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
