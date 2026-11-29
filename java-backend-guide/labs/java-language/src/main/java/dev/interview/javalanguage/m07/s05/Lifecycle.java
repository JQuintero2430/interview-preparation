package dev.interview.javalanguage.m07.s05;

// An enum can be a permitted subtype: its constants become case labels of a switch over OrderEvent.
public enum Lifecycle implements OrderEvent {
    ARCHIVED,
    PURGED
}
