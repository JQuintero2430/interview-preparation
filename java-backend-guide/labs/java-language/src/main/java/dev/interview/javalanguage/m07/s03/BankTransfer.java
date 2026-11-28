package dev.interview.javalanguage.m07.s03;

public record BankTransfer(String iban, long amountCents) implements Payment {}
