package dev.interview.jvm.m08.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.support.ClassFileView;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NativeMethodTest {

    @Test
    @DisplayName("M08 §8 · a native method has ACC_NATIVE and no Code attribute")
    void nativeMethod_hasNoCode() throws IOException {
        MethodModel checksum = checksumMethod();

        assertThat(ClassFileView.flagsOf(checksum)).contains(AccessFlag.NATIVE, AccessFlag.STATIC);
        assertThat(checksum.code()).isEmpty();
        assertThat(checksum.methodType().stringValue()).isEqualTo("([B)I");
    }

    @Test
    @DisplayName("M08 §8 · calling a native method with no library bound throws UnsatisfiedLinkError")
    void unboundNativeMethod_throws() {
        assertThatThrownBy(() -> JniChecksum.checksum(new byte[] {1, 2, 3}))
                .isInstanceOf(UnsatisfiedLinkError.class)
                .hasMessage("'int dev.interview.jvm.m08.s08.JniChecksum.checksum(byte[])'");
    }

    @Test
    @DisplayName("M08 §8 · loading a library that is not on java.library.path throws UnsatisfiedLinkError")
    void missingLibrary_throws() {
        assertThatThrownBy(JniChecksum::loadLibrary)
                .isInstanceOf(UnsatisfiedLinkError.class)
                .hasMessageStartingWith("no checksum in java.library.path");
    }

    private static MethodModel checksumMethod() throws IOException {
        try (InputStream in = JniChecksum.class.getResourceAsStream("JniChecksum.class")) {
            return ClassFileView.of(in.readAllBytes())
                    .firstMethodStartingWith("checksum")
                    .orElseThrow();
        }
    }
}
