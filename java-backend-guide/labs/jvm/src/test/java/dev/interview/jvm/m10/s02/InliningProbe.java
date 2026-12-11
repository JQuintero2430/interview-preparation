package dev.interview.jvm.m10.s02;

// Child-JVM main for §2's inlining test. caller() calls a small method and a large one at every call, so both call
// sites are hot; copy() calls System.arraycopy, which HotSpot replaces with an intrinsic.
public final class InliningProbe {

    private static final int CALLS = 200_000;

    private InliningProbe() {}

    static int small(int x) {
        return x * 31 + 7;
    }

    // 60 dependent statements: well over FreqInlineSize (325 bytecode bytes), the largest callee C2 inlines.
    static int big(int x) {
        int a = x;
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        a = a * 3 + 1;
        a = a ^ (a >>> 3);
        a = a * 5 + 2;
        a = a ^ (a >>> 5);
        a = a * 7 + 3;
        a = a ^ (a >>> 7);
        return a;
    }

    static int caller(int x) {
        return small(x) + big(x);
    }

    static void copy(int[] source, int[] target) {
        System.arraycopy(source, 0, target, 0, source.length);
    }

    public static void main(String[] args) {
        int[] source = new int[16];
        int[] target = new int[16];
        long sum = 0;
        for (int i = 0; i < CALLS; i++) {
            sum += caller(i);
            copy(source, target);
        }
        System.out.println("result " + sum);
    }
}
