package dev.interview.jvm.m08.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.foreign.Arena;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ForeignFunctionTest {

    @Test
    @DisplayName("M08 §8 · an FFM downcall to strlen returns the length of a C string")
    void strlen_returnsLength() throws Throwable {
        assertThat(NativeStrings.strlen("Hello, native")).isEqualTo(13L);
        assertThat(NativeStrings.strlenHandle().type().toString()).isEqualTo("(MemorySegment)long");
    }

    @Test
    @DisplayName("M08 §8 · strlen counts UTF-8 bytes, not Java chars")
    void strlen_countsUtf8Bytes() throws Throwable {
        String text = "héllo";

        assertThat(text.length()).isEqualTo(5);
        assertThat(NativeStrings.strlen(text)).isEqualTo(6L);
    }

    @Test
    @DisplayName("M08 §8 · allocateFrom copies a string off-heap as UTF-8 with a terminating NUL")
    void allocateFrom_addsTerminator() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cString = arena.allocateFrom("abc");

            assertThat(cString.byteSize()).isEqualTo(4L);
            assertThat(cString.get(ValueLayout.JAVA_BYTE, 3)).isZero();
            assertThat(cString.isNative()).isTrue();
            assertThat(cString.getString(0)).isEqualTo("abc");
        }
    }

    @Test
    @DisplayName("M08 §8 · a looked-up symbol is a zero-length segment that cannot be read")
    void symbol_isZeroLengthSegment() {
        MemorySegment strlen =
                Linker.nativeLinker().defaultLookup().find("strlen").orElseThrow();

        assertThat(strlen.byteSize()).isZero();
        assertThat(strlen.address()).isNotZero();
        assertThatThrownBy(() -> strlen.get(ValueLayout.JAVA_BYTE, 0))
                .isInstanceOf(IndexOutOfBoundsException.class)
                .hasMessageContaining("byteSize: 0");
    }

    @Test
    @DisplayName("M08 §8 · a symbol the library does not export is an empty Optional")
    void missingSymbol_isEmpty() {
        assertThat(Linker.nativeLinker().defaultLookup().find("no_such_function_m08"))
                .isEmpty();
    }
}
