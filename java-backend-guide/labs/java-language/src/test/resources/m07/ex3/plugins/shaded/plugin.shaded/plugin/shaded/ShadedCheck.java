package plugin.shaded;

import dev.interview.javalanguage.m07.ex3.api.Plugin;
import dev.interview.javalanguage.m07.ex3.model.Order;
import dev.interview.javalanguage.m07.ex3.model.Verdict;
import text.format.Formats;

public final class ShadedCheck implements Plugin {

    @Override
    public String name() {
        return "shaded";
    }

    @Override
    public Verdict check(Order order) {
        return new Verdict(name(), true, Formats.money(order.amountCents()));
    }
}
