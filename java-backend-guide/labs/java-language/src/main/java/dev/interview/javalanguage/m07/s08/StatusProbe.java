package dev.interview.javalanguage.m07.s08;

import java.net.URI;

// The outcome of one status call: the partner answered (any status code), or the call failed.
public sealed interface StatusProbe {

    URI uri();

    record Answered(URI uri, int statusCode, String body) implements StatusProbe {}

    record Failed(URI uri, String reason) implements StatusProbe {}
}
