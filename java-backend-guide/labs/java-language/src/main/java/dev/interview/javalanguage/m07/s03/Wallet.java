package dev.interview.javalanguage.m07.s03;

// The one deliberate extension point: partners add their wallets without touching this package.
public non-sealed interface Wallet extends Payment {

    String provider();
}
