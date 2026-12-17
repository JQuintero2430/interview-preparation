package dev.interview.concurrency.m11.s03;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

// Child-JVM main (Linux only): starts two threads with Java priorities 1 and 10, then prints the Java priority and
// the nice value the kernel holds for each of them, read from /proc/self/task/<tid>/stat. HotSpot gives the
// native thread the Java thread's name, so the task is found by its comm field.
public final class PriorityNiceProbe {

    private PriorityNiceProbe() {}

    public static void main(String[] args) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Thread low = Thread.ofPlatform()
                .name("prio-min")
                .priority(Thread.MIN_PRIORITY)
                .start(() -> await(done));
        Thread high = Thread.ofPlatform()
                .name("prio-max")
                .priority(Thread.MAX_PRIORITY)
                .start(() -> await(done));
        System.out.println("process nice=" + niceOf(Path.of("/proc/self/stat")));
        for (Thread thread : new Thread[] {low, high}) {
            System.out.println(thread.getName() + " priority=" + thread.getPriority() + " nice=" + niceOf(thread));
        }
        done.countDown();
    }

    private static void await(CountDownLatch done) {
        try {
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String niceOf(Thread thread) throws IOException {
        try (DirectoryStream<Path> tasks = Files.newDirectoryStream(Path.of("/proc/self/task"))) {
            for (Path task : tasks) {
                if (thread.getName().equals(commOf(task))) {
                    return niceOf(task.resolve("stat"));
                }
            }
        }
        return "not found";
    }

    private static String commOf(Path task) {
        try {
            return Files.readString(task.resolve("comm")).strip();
        } catch (IOException e) {
            return ""; // the task ended while the directory was listed
        }
    }

    // Field 19 of stat is the nice value; fields are counted after the parenthesised command name.
    private static String niceOf(Path stat) throws IOException {
        String line = Files.readString(stat);
        String[] afterCommand = line.substring(line.lastIndexOf(')') + 2).split(" ");
        return afterCommand[16];
    }
}
