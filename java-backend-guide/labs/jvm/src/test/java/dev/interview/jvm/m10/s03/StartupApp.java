package dev.interview.jvm.m10.s03;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// Child-JVM main for §3: a short program whose start-up loads a few hundred JDK classes (streams, collectors,
// lambdas, a record) and two application classes. AppJar packs it, so the AOT cache can serve it from a JAR.
public final class StartupApp {

    record Order(String id, int cents) {}

    private StartupApp() {}

    public static void main(String[] args) {
        List<Order> orders = IntStream.range(0, 1_000)
                .mapToObj(i -> new Order("o" + i, i * 7))
                .toList();
        int even = orders.stream()
                .filter(order -> order.cents() % 2 == 0)
                .mapToInt(Order::cents)
                .sum();
        Map<Boolean, Long> large = orders.stream()
                .collect(Collectors.partitioningBy(order -> order.cents() > 3_000, Collectors.counting()));
        System.out.println("even=" + even + " large=" + large);
    }
}
