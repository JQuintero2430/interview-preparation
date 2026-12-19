package dev.interview.concurrency.m11.s10;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// The fix for LeakyPriceAlert (M11 §10): the constructor only assigns fields, and a static factory subscribes the
// finished object. Nobody can see the alert before its constructor ends, so onPrice always reads the real threshold.
public final class PriceAlert implements PriceListener {

    private final List<Long> triggeredPrices = new CopyOnWriteArrayList<>();
    private final long thresholdInCents;

    private PriceAlert(long thresholdInCents) {
        this.thresholdInCents = thresholdInCents;
    }

    public static PriceAlert subscribe(PriceFeed feed, long thresholdInCents) {
        PriceAlert alert = new PriceAlert(thresholdInCents); // constructor finished: the object is complete
        feed.subscribe(alert); // only now does anyone else get a reference
        return alert;
    }

    @Override
    public void onPrice(long priceInCents) {
        if (priceInCents > thresholdInCents) {
            triggeredPrices.add(priceInCents);
        }
    }

    public List<Long> triggeredPrices() {
        return List.copyOf(triggeredPrices);
    }
}
