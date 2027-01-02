package dev.interview.concurrency.m13.ex3;

import java.io.IOException;
import java.util.Optional;

// The single reader (Ex13.3): from the resume point onwards, take a permit, read a chunk, hand it to the uploads.
// When maxInFlight chunks are in memory it waits for a permit, which is the back-pressure. It stops at the end of the
// file, at a read failure, or when stop() sets the flag and interrupts it. A read cut short by that interrupt is not
// reported as a failure: an interrupt closes an interruptible channel and the read throws, which is expected here.
final class ChunkReader implements Runnable {

    private final ChunkSource source;
    private final ChunkLedger ledger;
    private final ChunkUploads uploads;
    private final long firstIndex;
    private volatile boolean stopped;

    ChunkReader(ChunkSource source, ChunkLedger ledger, ChunkUploads uploads, long firstIndex) {
        this.source = source;
        this.ledger = ledger;
        this.uploads = uploads;
        this.firstIndex = firstIndex;
    }

    @Override
    public void run() {
        try {
            for (long index = firstIndex; !stopped && readOne(index); index++) {
                // readOne admitted the chunk and started its first attempt
            }
        } catch (InterruptedException e) {
            // stop() interrupted the wait for a permit: leave quietly
        } catch (IOException e) {
            if (!stopped) {
                ledger.readFailed(e);
            }
        } finally {
            ledger.readingDone();
        }
    }

    void stop() {
        stopped = true;
    }

    private boolean readOne(long index) throws InterruptedException, IOException {
        ledger.awaitPermit();
        Optional<Chunk> chunk = readOrReturnPermit(index);
        chunk.ifPresent(read -> {
            ledger.admit(read);
            uploads.firstAttempt(read);
        });
        return chunk.isPresent();
    }

    private Optional<Chunk> readOrReturnPermit(long index) throws IOException {
        boolean admitted = false;
        try {
            Optional<Chunk> chunk = source.read(index);
            admitted = chunk.isPresent();
            return chunk;
        } finally {
            if (!admitted) {
                ledger.returnPermit();
            }
        }
    }
}
