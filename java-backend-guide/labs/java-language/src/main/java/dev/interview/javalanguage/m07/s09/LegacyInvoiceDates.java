package dev.interview.javalanguage.m07.s09;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;

// Java 7 style. The SimpleDateFormat takes the JVM's default zone when it is created and is lenient by
// default; it is also not thread-safe, so an instance of this class must not be shared between threads.
public final class LegacyInvoiceDates {

    private final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd");

    public String issueDate(Date now) {
        return format.format(now);
    }

    public Date parse(String text) throws ParseException {
        return format.parse(text);
    }
}
