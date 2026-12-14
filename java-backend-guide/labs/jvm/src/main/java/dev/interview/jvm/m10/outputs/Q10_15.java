package dev.interview.jvm.m10.outputs;

// Q10.15: a catalog service whose two request types share one CPU-heavy helper. score() is the hot method: it is the
// top frame of almost every CPU sample. Which caller makes it hot is a property of the path, not of the method:
// importCatalog() asks score() for three times the work that search() does. The allocation profile has another
// leader: search() renders a result page, and that page is most of the bytes this service allocates.
public final class Q10_15 {

    private static final int SEARCH_ROUNDS = 20_000;
    private static final int IMPORT_ROUNDS = 60_000;
    private static final int PAGE_REPEATS = 400;

    // The last rendered page escapes through this field, so escape analysis cannot remove its allocation (08 §3).
    private static volatile String lastPage;

    private Q10_15() {}

    static long score(String sku, int rounds) {
        long hash = 7;
        for (int i = 0; i < rounds; i++) {
            hash = hash * 31 + sku.charAt(i % sku.length());
        }
        return hash;
    }

    static long search(String query) {
        lastPage = query.repeat(PAGE_REPEATS); // the result page: about 2.4 KB per search
        return score(query, SEARCH_ROUNDS);
    }

    static long importCatalog(String sku) {
        return score(sku, IMPORT_ROUNDS);
    }

    // One request of each kind per round, so both paths run equally often.
    public static long serve(int rounds) {
        long sink = 0;
        for (int round = 0; round < rounds; round++) {
            sink += search("shoe-" + (round % 10));
            sink += importCatalog("SKU-" + round);
        }
        return sink;
    }

    public static void main(String[] args) {
        System.out.println(serve(Integer.parseInt(args[0])));
    }
}
