package dev.interview.concurrency.m11.s06;

// Which monitor each kind of method locks (M11 §6). The instance methods marked synchronized lock this object; the
// static ones lock SeatCounter.class; venue() locks nothing. Holding one of those monitors blocks only the code that
// asks for the same monitor.
public final class SeatCounter {

    private static int countersOpened;

    private final String venue;
    private int booked;

    public SeatCounter(String venue) {
        this.venue = venue;
        opened();
    }

    public synchronized void book() { // locks this
        booked++;
    }

    public synchronized int booked() { // locks this too: the read needs the lock for visibility (§8)
        return booked;
    }

    public String venue() { // no lock: a final field, safe to read without one (§10)
        return venue;
    }

    public static synchronized int countersOpened() { // locks SeatCounter.class
        return countersOpened;
    }

    private static synchronized void opened() { // locks SeatCounter.class
        countersOpened++;
    }
}
