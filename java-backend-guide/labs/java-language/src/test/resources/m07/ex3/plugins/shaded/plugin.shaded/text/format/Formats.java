package text.format;

// A copy of the helper's class, shaded into the plugin's own module under the helper's package name.
public final class Formats {

    private Formats() {}

    public static String money(long cents) {
        return String.format(java.util.Locale.ROOT, "%d.%02d", cents / 100, cents % 100);
    }
}
