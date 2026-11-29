package dev.interview.javalanguage.m07.s05;

public record Cancelled(String orderId, String reason) implements OrderEvent {}
