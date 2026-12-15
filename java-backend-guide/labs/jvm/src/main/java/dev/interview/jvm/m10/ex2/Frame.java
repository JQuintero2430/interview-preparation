package dev.interview.jvm.m10.ex2;

// One "at ..." line of a stack: the method ("dev.x.Cache.read") and where in it ("Cache.java:42", "Native Method",
// "Unknown Source"). Analyses that compare frames across threads or dumps use the method only: a thread looping inside
// one method is sampled at a different line each time.
public record Frame(String method, String location) {

    static Frame parse(String text) {
        int open = text.indexOf('(');
        if (open < 0 || !text.endsWith(")")) {
            return new Frame(text, "");
        }
        return new Frame(text.substring(0, open), text.substring(open + 1, text.length() - 1));
    }
}
