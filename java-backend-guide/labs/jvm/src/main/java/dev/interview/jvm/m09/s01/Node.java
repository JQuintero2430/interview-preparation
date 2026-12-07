package dev.interview.jvm.m09.s01;

// A mutable link, so two nodes can point at each other and form a cycle (records cannot: their fields are final).
public final class Node {

    private final String name;
    private Node next;

    public Node(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    public Node next() {
        return next;
    }

    public void linkTo(Node other) {
        this.next = other;
    }
}
