package dev.interview.javalanguage.m07.outputs;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Q07.24: a nightly billing job at 02:30 local time, triggered two ways. The first fires whenever the wall
// clock reads 02:30, which is what goes wrong twice a year; the second resolves one instant per business date
// and refuses a second run for the same date.
public final class Q07_24 {

    private static final Duration TICK = Duration.ofMinutes(1);

    private Q07_24() {}

    // The buggy trigger: a minute tick that fires when the local time in the zone equals runAt.
    public static List<Instant> wallClockFirings(LocalTime runAt, ZoneId zone, Instant from, Instant to) {
        List<Instant> firings = new ArrayList<>();
        for (Instant tick = from; tick.isBefore(to); tick = tick.plus(TICK)) {
            if (LocalTime.ofInstant(tick, zone).equals(runAt)) {
                firings.add(tick);
            }
        }
        return firings;
    }

    // The fix, part 1: one instant per business date. A gap moves the run forward, an overlap takes the
    // earlier offset (ZonedDateTime's documented rules).
    public static Instant runInstant(LocalDate businessDate, LocalTime runAt, ZoneId zone) {
        return businessDate.atTime(runAt).atZone(zone).toInstant();
    }

    // The fix, part 2: the run is keyed by its business date, so a second trigger for the same date does
    // nothing. A failed run releases its key so it can be retried. In production the key is a unique row.
    public static final class BillingRunLedger {

        private final Set<LocalDate> completed = ConcurrentHashMap.newKeySet();

        public boolean runOnce(LocalDate businessDate, Runnable billing) {
            if (!completed.add(businessDate)) {
                return false;
            }
            try {
                billing.run();
                return true;
            } catch (RuntimeException e) {
                completed.remove(businessDate);
                throw e;
            }
        }
    }
}
