package dev.interview.jvm.m08.ex2;

import dev.interview.jvm.support.AgentJar.SizeAgent;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

// Run in a child JVM started with the AgentJar agent and --add-opens for java.lang, java.time and java.util. Prints,
// for the sample PriceEntry and its CompactPriceEntry, "<label>.shallow=<bytes>", "<label>.retained=<bytes>" and one
// "<label>.part=<class>|<array length or -1>|<bytes>" line per object of the graph.
public final class FootprintProbe {

    private FootprintProbe() {}

    // Tier quantities above 127, so no tier is one of Integer.valueOf's cached boxes.
    static PriceEntry sample() {
        return new PriceEntry(
                4_211_337L, 1234.5, "EUR", LocalDateTime.of(2026, 12, 6, 10, 15, 30), List.of(500, 1_000, 5_000));
    }

    public static void main(String[] args) {
        PriceEntry entry = sample();
        // The literal "EUR" is interned: every entry in EUR points at this one String, so dropping an entry frees none
        // of it.
        Set<Object> shared = Collections.newSetFromMap(new IdentityHashMap<>());
        shared.add("EUR");
        print("PriceEntry", Footprint.of(entry, shared::contains, SizeAgent::sizeOf));
        print("CompactPriceEntry", Footprint.of(CompactPriceEntry.from(entry), shared::contains, SizeAgent::sizeOf));
    }

    private static void print(String label, Footprint footprint) {
        System.out.println(label + ".shallow=" + footprint.shallowBytes());
        System.out.println(label + ".retained=" + footprint.retainedBytes());
        footprint
                .parts()
                .forEach(part -> System.out.println(
                        label + ".part=" + part.type().getName() + "|" + part.arrayLength() + "|" + part.bytes()));
    }
}
