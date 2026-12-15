package dev.interview.jvm.m10.ex2;

// One lock a thread dump names: the object's address and its class, as in "<0x000000073782ad78> (a Foo)".
// The address identifies the lock inside one dump only; the next dump of the same JVM may show another address for
// the same object, because a collection can move it.
public record LockRef(String address, String className) {}
