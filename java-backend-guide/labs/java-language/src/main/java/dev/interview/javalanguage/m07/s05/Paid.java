package dev.interview.javalanguage.m07.s05;

public record Paid(String orderId, long amountCents) implements OrderEvent {}
