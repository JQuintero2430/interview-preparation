package dev.interview.jvm.m08.s06;

// Implementing Comparable<Version> makes javac add a bridge method compareTo(Object), because after erasure the
// interface method takes an Object (link 03 for erasure).
public record Version(int major, int minor) implements Comparable<Version> {

    @Override
    public int compareTo(Version other) {
        int byMajor = Integer.compare(major, other.major);
        return byMajor != 0 ? byMajor : Integer.compare(minor, other.minor);
    }
}
