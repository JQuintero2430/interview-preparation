package plugin.blocklist.internal;

import dev.interview.javalanguage.m07.ex3.api.Plugin;
import dev.interview.javalanguage.m07.ex3.model.Order;
import dev.interview.javalanguage.m07.ex3.model.Verdict;
import java.util.Set;
import text.format.Formats;

public final class BlocklistCheck implements Plugin {

    private final Set<String> blocked = Set.of("ORD-13");

    @Override
    public String name() {
        return "blocklist";
    }

    @Override
    public Verdict check(Order order) {
        boolean accepted = !blocked.contains(order.id());
        return new Verdict(name(), accepted, (accepted ? "allowed " : "blocked ") + Formats.money(order.amountCents()));
    }
}
