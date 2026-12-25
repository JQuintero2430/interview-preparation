package dev.interview.concurrency.m12.s12;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

// M12 §12: an append-only record of every posting, kept apart from the ledger it checks. Each entry carries a
// sequence number from one atomic counter and the name of the thread that posted it, so an investigation can put
// the postings of one account in order and see which threads interleaved.
public final class Journal {

    public record Entry(long sequence, String thread, Posting posting) {}

    private final AtomicLong sequence = new AtomicLong();
    private final Queue<Entry> entries = new ConcurrentLinkedQueue<>();

    public Entry record(Posting posting) {
        Entry entry =
                new Entry(sequence.incrementAndGet(), Thread.currentThread().getName(), posting);
        entries.add(entry);
        return entry;
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    public Map<String, Long> expectedBalances() {
        return entries.stream()
                .map(Entry::posting)
                .collect(Collectors.groupingBy(Posting::account, Collectors.summingLong(Posting::cents)));
    }
}
