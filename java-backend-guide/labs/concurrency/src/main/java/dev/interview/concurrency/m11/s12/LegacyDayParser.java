package dev.interview.concurrency.m11.s12;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.TimeZone;

// The bug (M11 §12): one SimpleDateFormat shared by every thread. Its Javadoc says date formats are not synchronized
// and recommends one instance per thread; parse and format keep intermediate results in fields of the instance, so
// concurrent calls can interfere.
public final class LegacyDayParser {

    private static final SimpleDateFormat DAY = utcDays();

    private LegacyDayParser() {}

    public static Date parse(String text) throws ParseException {
        return DAY.parse(text);
    }

    public static SimpleDateFormat utcDays() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd");
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format;
    }
}
