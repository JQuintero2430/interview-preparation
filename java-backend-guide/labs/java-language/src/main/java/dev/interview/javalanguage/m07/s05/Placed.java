package dev.interview.javalanguage.m07.s05;

public record Placed(String orderId, long totalCents) implements OrderEvent {}
