package dev.interview.jvm.m10.s09;

// The class OomProbe defines again and again as a hidden class: a few methods, so each copy has some metadata.
final class MetaspaceTemplate {

    private int count;

    int next() {
        return ++count;
    }

    String describe() {
        return "template " + count;
    }
}
