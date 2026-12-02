package dev.interview.javalanguage.m07.ex3.model;

import java.util.Objects;

// One plugin's answer for one order.
public record Verdict(String plugin, boolean accepted, String reason) {

    public Verdict {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(reason, "reason");
    }
}
