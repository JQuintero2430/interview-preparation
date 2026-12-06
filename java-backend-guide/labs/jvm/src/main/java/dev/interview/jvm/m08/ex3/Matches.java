package dev.interview.jvm.m08.ex3;

import java.lang.reflect.Constructor;
import java.util.List;

// What PropertyMatcher found for one (source, target) pair: how to create the target, which components go to
// which setters, and the report both copiers return.
record Matches(Constructor<?> constructor, List<PropertyMatch> matched, CopyReport report) {

    Matches {
        matched = List.copyOf(matched);
    }
}
