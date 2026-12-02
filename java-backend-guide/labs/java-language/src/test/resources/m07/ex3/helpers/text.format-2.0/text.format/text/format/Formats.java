package text.format;

// Version 2.0: currency last. Same module name, same package, same class: an incompatible change of output.
public final class Formats {

    private Formats() {}

    public static String money(long cents) {
        return String.format(java.util.Locale.ROOT, "%d.%02d EUR", cents / 100, cents % 100);
    }
}
