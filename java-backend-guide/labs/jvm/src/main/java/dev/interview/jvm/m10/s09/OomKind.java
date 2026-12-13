package dev.interview.jvm.m10.s09;

import java.util.Arrays;
import java.util.List;

// Reads the first thing to read after an OutOfMemoryError: its message, which names the memory that ran out. Each
// kind records whether HotSpot reports it through its OutOfMemoryError hook, the one that -XX:+ExitOnOutOfMemoryError,
// -XX:+CrashOnOutOfMemoryError, -XX:+HeapDumpOnOutOfMemoryError and -XX:OnOutOfMemoryError act on
// (report_java_out_of_memory in HotSpot's debug.cpp). The direct-buffer error is thrown by Java code in java.nio.Bits
// and the native-thread error by the thread-start code without that hook, so none of those flags fire for them.
// Older message texts (Java 8 and 11) are recognized too, because logs from older JVMs are still read.
public enum OomKind {
    JAVA_HEAP("the Java heap (-Xmx)", true, "Java heap space"),
    GC_OVERHEAD(
            "the Java heap, nearly full while the Parallel collector runs almost all the time",
            true,
            "GC overhead limit exceeded"),
    METASPACE("class metadata (-XX:MaxMetaspaceSize)", true, "Metaspace"),
    COMPRESSED_CLASS_SPACE("the compressed class space (-XX:CompressedClassSpaceSize)", true, "Compressed class space"),
    ARRAY_SIZE(
            "nothing: one array longer than the VM supports was requested",
            true,
            "Requested array size exceeds VM limit"),
    DIRECT_BUFFER("direct buffer memory (-XX:MaxDirectMemorySize)", false, "Cannot reserve ", "Direct buffer memory"),
    NATIVE_THREAD(
            "a native thread: native memory or a process or container limit",
            false,
            "unable to create native thread",
            "unable to create new native thread"),
    UNKNOWN("unknown: read the stack trace; Java code can throw OutOfMemoryError with any message", false);

    private final String exhausted;
    private final boolean jvmHookFires;
    private final List<String> messagePrefixes;

    OomKind(String exhausted, boolean jvmHookFires, String... messagePrefixes) {
        this.exhausted = exhausted;
        this.jvmHookFires = jvmHookFires;
        this.messagePrefixes = List.of(messagePrefixes);
    }

    // The message of the error, or a whole log line such as "java.lang.OutOfMemoryError: Metaspace".
    public static OomKind of(String messageOrLine) {
        String message = messageOrLine == null ? "" : stripClassName(messageOrLine);
        return Arrays.stream(values())
                .filter(kind -> kind.messagePrefixes.stream().anyMatch(message::startsWith))
                .findFirst()
                .orElse(UNKNOWN);
    }

    public String exhausted() {
        return exhausted;
    }

    // Whether -XX:+ExitOnOutOfMemoryError and its siblings react to this kind in HotSpot 25.
    public boolean jvmHookFires() {
        return jvmHookFires;
    }

    private static String stripClassName(String line) {
        String marker = "java.lang.OutOfMemoryError: ";
        int at = line.indexOf(marker);
        return at < 0 ? line : line.substring(at + marker.length());
    }
}
