package dev.interview.concurrency.m13.ex3;

import java.io.IOException;
import java.util.Optional;

// Where the chunks come from (Ex13.3), usually a file read at index × chunk size. Reading by index is what lets a
// restart begin after the last chunk the progress store has recorded. Empty means the end of the file.
@FunctionalInterface
public interface ChunkSource {

    Optional<Chunk> read(long index) throws IOException;
}
