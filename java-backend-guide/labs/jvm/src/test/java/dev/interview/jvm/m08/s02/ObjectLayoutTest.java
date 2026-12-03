package dev.interview.jvm.m08.s02;

import static dev.interview.jvm.m08.s02.FieldType.BYTE;
import static dev.interview.jvm.m08.s02.FieldType.INT;
import static dev.interview.jvm.m08.s02.FieldType.REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ObjectLayoutTest {

    @Test
    @DisplayName("M08 §2 · ObjectLayout pads a 13-byte object to 16 and a 17-byte object to 24")
    void padsToTheAlignment() {
        assertThat(ObjectLayout.DEFAULT.instanceSize(BYTE)).isEqualTo(16);
        assertThat(ObjectLayout.DEFAULT.instanceSize(INT, BYTE, BYTE)).isEqualTo(24);
    }

    @Test
    @DisplayName("M08 §2 · ObjectLayout counts a reference as 4 bytes with compressed oops and 8 without")
    void referenceSizeFollowsCompressedOops() {
        assertThat(ObjectLayout.DEFAULT.arraySize(REFERENCE, 10)).isEqualTo(56);
        assertThat(ObjectLayout.UNCOMPRESSED_OOPS.arraySize(REFERENCE, 10)).isEqualTo(96);
    }
}
