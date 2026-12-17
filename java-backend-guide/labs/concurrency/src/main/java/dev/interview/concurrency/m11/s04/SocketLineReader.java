package dev.interview.concurrency.m11.s04;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

// Reads lines from a classic java.net.Socket on its own platform thread (M11 §4). Thread.interrupt() does not unblock
// a platform thread that is blocked in a read on such a socket, so cancel() also closes the socket: the blocked read
// then fails with an IOException and the thread ends.
public final class SocketLineReader {

    private final Socket socket;
    private final Consumer<String> onLine;
    private final Thread thread;

    public SocketLineReader(String name, Socket socket, Consumer<String> onLine) {
        this.socket = socket;
        this.onLine = onLine;
        this.thread = Thread.ofPlatform().name(name).daemon(true).unstarted(this::readLines);
    }

    public Thread start() {
        thread.start();
        return thread;
    }

    public void cancel() {
        thread.interrupt(); // enough for code that checks the status, not for the blocked read
        try {
            socket.close(); // this is what unblocks the read
        } catch (IOException e) {
            // already closed: nothing left to unblock
        }
    }

    private void readLines() {
        try (BufferedReader in =
                new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                onLine.accept(line);
            }
        } catch (IOException e) {
            // the socket was closed by cancel() or by the peer: the reader ends
        }
    }
}
