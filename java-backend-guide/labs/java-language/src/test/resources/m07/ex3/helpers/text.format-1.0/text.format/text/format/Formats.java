package text.format;

// Version 1.0: currency first.
public final class Formats {

    private Formats() {}

    public static String money(long cents) {
        return String.format(java.util.Locale.ROOT, "EUR %d.%02d", cents / 100, cents % 100);
    }
}
