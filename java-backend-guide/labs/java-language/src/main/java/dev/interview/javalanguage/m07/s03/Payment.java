package dev.interview.javalanguage.m07.s03;

// A sum type: every payment is exactly one of the permitted kinds, and javac knows the full list.
public sealed interface Payment permits Card, BankTransfer, Wallet {

    long amountCents();
}
