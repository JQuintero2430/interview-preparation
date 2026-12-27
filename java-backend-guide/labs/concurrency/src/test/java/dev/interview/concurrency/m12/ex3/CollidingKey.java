package dev.interview.concurrency.m12.ex3;

// Test side: a key whose hash code the test chooses, so two different keys land in the same bin of a
// ConcurrentHashMap (equal hash codes). Equality still compares the name.
record CollidingKey(String name, int hash) {

    @Override
    public int hashCode() {
        return hash;
    }
}
