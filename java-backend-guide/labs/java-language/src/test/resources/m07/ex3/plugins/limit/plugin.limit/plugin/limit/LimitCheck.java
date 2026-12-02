package plugin.limit;

import module app.api; // Plugin, plus Order and Verdict from app.model, which app.api requires transitively

import text.format.Formats;

public final class LimitCheck implements Plugin {

    private final long limitCents = 50_000;

    @Override
    public String name() {
        return "limit";
    }

    @Override
    public Verdict check(Order order) {
        boolean accepted = order.amountCents() <= limitCents;
        return new Verdict(name(), accepted, (accepted ? "within " : "over ") + Formats.money(limitCents));
    }
}
