package dev.interview.concurrency.m12.ex1;

import java.time.Duration;
import java.util.Optional;

// Exercise 12.1: how a transfer takes the locks of its two accounts (a Strategy, so the deadlock-prone order and the
// safe one can run the same AccountService). Both methods either return with every lock they took held, or throw or
// return empty with none of them held.
public interface PairLocking {

    // Waits as long as it takes, but can be cancelled: an interrupt ends the wait with InterruptedException.
    HeldLocks lockBoth(Account from, Account to) throws InterruptedException;

    // Waits at most the timeout, in total, for both locks; empty when it could not take them in time.
    Optional<HeldLocks> tryLockBoth(Account from, Account to, Duration timeout) throws InterruptedException;
}
