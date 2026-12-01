package dev.interview.javalanguage.m07.ex1.legacy;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;

// The starting code of Ex07.1, kept for comparison: Java 7 style, before the migration.
// Every Calendar here takes the JVM's default zone, "now" is read from the system clock, and the
// formatter is one lenient, mutable instance shared by every thread that calls parse or format.
public final class LegacyBillingDates {

    private static final SimpleDateFormat FORMAT = new SimpleDateFormat("yyyy-MM-dd");

    // Adds one month to whatever the previous period end was, so a clamped day sticks.
    public Date nextPeriodEnd(Date start) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(start);
        calendar.add(Calendar.MONTH, 1);
        return calendar.getTime();
    }

    // Today's run at hour:minute in the default zone, or tomorrow's if it has passed.
    public Date nextRun(int hour, int minute) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        if (!calendar.getTime().after(new Date())) {
            calendar.add(Calendar.DAY_OF_MONTH, 1);
        }
        return calendar.getTime();
    }

    public static String format(Date date) {
        return FORMAT.format(date);
    }

    public static Date parse(String text) throws ParseException {
        return FORMAT.parse(text);
    }
}
