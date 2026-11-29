package dev.interview.javalanguage.m07.s05;

// The closed set of order events the router handles: three records and an enum of lifecycle markers.
public sealed interface OrderEvent permits Placed, Paid, Cancelled, Lifecycle {}
