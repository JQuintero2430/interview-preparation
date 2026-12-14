package dev.interview.jvm.m10.outputs;

// Q10.02: one small method that gets hot through many calls, and one long loop inside a single call. Q10OutputsTest
// runs it with -XX:+PrintCompilation and -XX:CompileOnly limited to discount and settle.
public final class Q10_02 {

    private Q10_02() {}

    static int discount(int cents) {
        return cents - cents / 10;
    }

    static long settle(int days) {
        long balance = 0;
        for (int day = 0; day < days; day++) {
            balance += (day % 7 == 0) ? 3 : 1;
        }
        return balance;
    }

    public static void main(String[] args) {
        long total = 0;
        for (int i = 0; i < 1_000_000; i++) {
            total += discount(i);
        }
        System.out.println(total);
        System.out.println(settle(200_000_000));
    }
}
