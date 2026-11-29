package dev.interview.javalanguage.m07.s04;

// Type patterns with instanceof: an early return on the negated test, and a test combined with &&.
public final class PayloadChecks {

    static final int LONG_TEXT_LENGTH = 20;

    private PayloadChecks() {}

    public static int textLength(Object payload) {
        if (!(payload instanceof String text)) {
            return 0;
        }
        return text.strip().length();
    }

    public static boolean isLongText(Object payload) {
        return payload instanceof String text && text.length() > LONG_TEXT_LENGTH;
    }
}
