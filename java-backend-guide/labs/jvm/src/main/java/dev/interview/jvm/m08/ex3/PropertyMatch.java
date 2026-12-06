package dev.interview.jvm.m08.ex3;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;

// One record component and the public setter that receives its value.
record PropertyMatch(RecordComponent component, Method setter) {}
