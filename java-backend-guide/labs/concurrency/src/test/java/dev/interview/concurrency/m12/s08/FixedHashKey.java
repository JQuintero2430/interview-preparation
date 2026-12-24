package dev.interview.concurrency.m12.s08;

// A key whose hash code is chosen by the test, so two keys can be forced into the same bin of a ConcurrentHashMap
// (equal hash codes) or into different bins (small distinct hash codes, below the table size). Equality still
// compares the name, so keys with the same hash are different keys.
record FixedHashKey(String name, int hash) {

    @Override
    public int hashCode() {
        return hash;
    }
}
