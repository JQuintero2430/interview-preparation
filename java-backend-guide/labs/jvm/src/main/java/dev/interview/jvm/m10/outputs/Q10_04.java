package dev.interview.jvm.m10.outputs;

// Q10.04: the code under review (rateFor) and the fix (rateForChecked). main calls one of them 200,000 times with a
// known tier, then once with an unknown tier, for the given number of rounds, and prints after each rare call what
// the caught exception carried (the review version) or the result (the fix).
// Args: "review" | "fixed", then the number of rounds.
public final class Q10_04 {

    private static final int[] RATE_BY_TIER = {3, 5, 8};
    private static final int DEFAULT_RATE = 10;
    private static final int UNKNOWN_TIER = 7;
    private static final int CALLS_PER_ROUND = 200_000;

    static Throwable lastError;

    private Q10_04() {}

    // The code under review: an unknown tier is "handled" by catching the exception the array access throws.
    static int rateFor(int tier) {
        try {
            return RATE_BY_TIER[tier];
        } catch (ArrayIndexOutOfBoundsException unknownTier) {
            lastError = unknownTier; // kept for the error log
            return DEFAULT_RATE;
        }
    }

    // The fix: the unknown tier is an ordinary, explicit branch.
    static int rateForChecked(int tier) {
        if (tier < 0 || tier >= RATE_BY_TIER.length) {
            return DEFAULT_RATE;
        }
        return RATE_BY_TIER[tier];
    }

    public static void main(String[] args) {
        boolean fixed = args[0].equals("fixed");
        int rounds = Integer.parseInt(args[1]);
        long sum = 0;
        for (int round = 0; round < rounds; round++) {
            for (int call = 0; call < CALLS_PER_ROUND; call++) {
                sum += fixed ? rateForChecked(call % 3) : rateFor(call % 3);
            }
            System.out.println("rare call " + round);
            sum += fixed ? rateForChecked(UNKNOWN_TIER) : rateFor(UNKNOWN_TIER);
            if (!fixed) {
                System.out.println(
                        "logged: " + lastError.getStackTrace().length + " frames, message " + lastError.getMessage());
            }
        }
        System.out.println("sum " + sum);
    }
}
