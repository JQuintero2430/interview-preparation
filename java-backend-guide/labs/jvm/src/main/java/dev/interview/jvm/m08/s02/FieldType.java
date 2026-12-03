package dev.interview.jvm.m08.s02;

// The storage size of each field or array component type in HotSpot on a 64-bit platform. A reference's size is not
// fixed: it is 4 bytes with compressed oops and 8 without, so ObjectLayout supplies it.
public enum FieldType {
    BOOLEAN(1),
    BYTE(1),
    CHAR(2),
    SHORT(2),
    INT(4),
    FLOAT(4),
    LONG(8),
    DOUBLE(8),
    REFERENCE(0);

    private final int bytes;

    FieldType(int bytes) {
        this.bytes = bytes;
    }

    int bytes() {
        return bytes;
    }
}
