package dev.interview.jvm.m10.s03;

// Child-JVM main for §3: one hot method, called once per iteration (argument = iterations). A training run with
// many iterations stores checksum's profile in the AOT cache; a short production run shows which tiers it uses.
public final class WarmupApp {

    private WarmupApp() {}

    static long checksum(String text) {
        long hash = 7;
        for (int i = 0; i < text.length(); i++) {
            hash = hash * 31 + text.charAt(i);
        }
        return hash;
    }

    public static void main(String[] args) {
        int iterations = Integer.parseInt(args[0]);
        long sum = 0;
        for (int i = 0; i < iterations; i++) {
            sum += checksum("order-" + i);
        }
        System.out.println("sum=" + sum);
    }
}
