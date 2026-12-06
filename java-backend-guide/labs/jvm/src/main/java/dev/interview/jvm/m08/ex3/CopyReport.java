package dev.interview.jvm.m08.ex3;

import java.util.List;

// Component names in declaration order: those copied, and those skipped because the target has no public setter.
public record CopyReport(List<String> copied, List<String> skipped) {

    public CopyReport {
        copied = List.copyOf(copied);
        skipped = List.copyOf(skipped);
    }
}
