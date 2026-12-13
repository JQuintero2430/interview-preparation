package dev.interview.jvm.m10.s09;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// R1: the message classifier, on the texts HotSpot 25 and the JDK 25 class library produce (asserted by
// OomMessagesTest) and on the older texts still found in Java 8 and 11 logs.
class OomKindTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            Java heap space                                                   | JAVA_HEAP
            GC overhead limit exceeded                                        | GC_OVERHEAD
            Metaspace                                                         | METASPACE
            Compressed class space                                            | COMPRESSED_CLASS_SPACE
            Requested array size exceeds VM limit                             | ARRAY_SIZE
            Cannot reserve 8192 bytes of direct buffer memory (allocated: 1048576, limit: 1048576) | DIRECT_BUFFER
            Direct buffer memory                                              | DIRECT_BUFFER
            unable to create native thread: possibly out of memory or process/resource limits reached | NATIVE_THREAD
            unable to create new native thread                                | NATIVE_THREAD
            Ran out of report slots                                           | UNKNOWN
            """)
    @DisplayName("M10 §9 · the message names the kind, in today's and older wordings")
    void classifiesMessages(String message, OomKind expected) {
        assertThat(OomKind.of(message)).isEqualTo(expected);
    }

    @Test
    @DisplayName("M10 §9 · a whole log line is classified by the message after the class name")
    void classifiesLogLines() {
        assertThat(OomKind.of("Exception in thread \"main\" java.lang.OutOfMemoryError: Metaspace"))
                .isEqualTo(OomKind.METASPACE);
        assertThat(OomKind.of("Terminating due to java.lang.OutOfMemoryError: Java heap space"))
                .isEqualTo(OomKind.JAVA_HEAP);
        assertThat(OomKind.of(null)).isEqualTo(OomKind.UNKNOWN);
    }

    @Test
    @DisplayName("M10 §9 · only the kinds HotSpot reports through its OutOfMemoryError hook trigger the -XX flags")
    void hookCoverage() {
        assertThat(OomKind.JAVA_HEAP.jvmHookFires()).isTrue();
        assertThat(OomKind.GC_OVERHEAD.jvmHookFires()).isTrue();
        assertThat(OomKind.METASPACE.jvmHookFires()).isTrue();
        assertThat(OomKind.COMPRESSED_CLASS_SPACE.jvmHookFires()).isTrue();
        assertThat(OomKind.ARRAY_SIZE.jvmHookFires()).isTrue();
        assertThat(OomKind.DIRECT_BUFFER.jvmHookFires()).isFalse();
        assertThat(OomKind.NATIVE_THREAD.jvmHookFires()).isFalse();
        assertThat(OomKind.UNKNOWN.jvmHookFires()).isFalse();
    }
}
