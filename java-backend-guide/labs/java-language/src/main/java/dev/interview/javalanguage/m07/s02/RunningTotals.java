package dev.interview.javalanguage.m07.s02;

import java.util.List;

public final class RunningTotals {

    private RunningTotals() {}

    // var is the only way to declare this local: its type is an anonymous class with two
    // extra fields, which no type name can denote.
    public static String summarize(List<Integer> amountsCents) {
        var totals = new Object() {
            int count;
            long sumCents;
        };
        for (var amount : amountsCents) {
            totals.count++;
            totals.sumCents += amount;
        }
        return totals.count + " payments, " + totals.sumCents + " cents";
    }
}
