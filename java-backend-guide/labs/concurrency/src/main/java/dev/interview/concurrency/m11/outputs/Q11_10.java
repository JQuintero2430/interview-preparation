package dev.interview.concurrency.m11.outputs;

import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

// Q11.10: a report export that writes pages with a throttle pause between them. The swallowing version logs the
// InterruptedException from the pause and goes on, so Future.cancel(true) is lost; the cancellable version lets the
// exception end the loop and restores the interrupt status at the Runnable boundary.
public final class Q11_10 {

    private Q11_10() {}

    // The export as shipped: write a page, then pause so the database is not hammered. The catch clears the only
    // record of the cancel request, and the loop starts the next page.
    public static final class SwallowingExport implements Runnable {

        private final IntConsumer writePage;
        private final int pages;
        private final Duration throttle;
        private final Consumer<String> log;

        public SwallowingExport(IntConsumer writePage, int pages, Duration throttle, Consumer<String> log) {
            this.writePage = writePage;
            this.pages = pages;
            this.throttle = throttle;
            this.log = log;
        }

        @Override
        public void run() {
            for (int page = 1; page <= pages; page++) {
                writePage.accept(page);
                try {
                    Thread.sleep(throttle);
                } catch (InterruptedException e) {
                    log.accept("export interrupted at page " + page + ", continuing");
                }
            }
        }
    }

    // The fix: the pause propagates InterruptedException out of the loop, and run() restores the status and stops.
    public static final class CancellableExport implements Runnable {

        private final IntConsumer writePage;
        private final int pages;
        private final Duration throttle;
        private final Consumer<String> log;

        public CancellableExport(IntConsumer writePage, int pages, Duration throttle, Consumer<String> log) {
            this.writePage = writePage;
            this.pages = pages;
            this.throttle = throttle;
            this.log = log;
        }

        @Override
        public void run() {
            try {
                writeAll();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // run() cannot rethrow: keep the request visible to the pool
                log.accept("export cancelled: " + e.getMessage());
            }
        }

        private void writeAll() throws InterruptedException {
            for (int page = 1; page <= pages; page++) {
                writePage.accept(page);
                Thread.sleep(throttle); // throws at once if the status is already set
            }
        }
    }
}
