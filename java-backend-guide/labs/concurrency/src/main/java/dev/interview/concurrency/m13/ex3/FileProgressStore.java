package dev.interview.concurrency.m13.ex3;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;

// A ProgressStore in one small file (Ex13.3). A save writes the new value to a temporary file next to it, forces it to
// the storage device, and renames it over the old file, so a crash in the middle leaves the old value or the new
// one, never half a number. Saves are serialized by the caller (ProgressTracker holds its lock while saving).
public final class FileProgressStore implements ProgressStore {

    private final Path file;
    private final Path temp;

    public FileProgressStore(Path file) {
        this.file = file;
        this.temp = file.resolveSibling(file.getFileName() + ".tmp");
    }

    @Override
    public long lastContiguous() {
        if (!Files.exists(file)) {
            return NOTHING;
        }
        try {
            return Long.parseLong(Files.readString(file, US_ASCII).strip());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read progress from " + file, e);
        }
    }

    @Override
    public void save(long lastContiguous) {
        try {
            writeDurably(Long.toString(lastContiguous));
            Files.move(temp, file, ATOMIC_MOVE); // replaces the old file on Linux (lab); the Javadoc leaves it open
        } catch (IOException e) {
            throw new UncheckedIOException("cannot save progress to " + file, e);
        }
    }

    private void writeDurably(String value) throws IOException {
        try (FileChannel channel = FileChannel.open(temp, CREATE, WRITE, TRUNCATE_EXISTING)) {
            ByteBuffer bytes = ByteBuffer.wrap(value.getBytes(US_ASCII));
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            channel.force(true);
        }
    }
}
