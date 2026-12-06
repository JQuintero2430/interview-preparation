package dev.interview.jvm.m08.ex3;

// Carries a checked exception thrown by a constructor or setter during a copy. Unchecked ones are rethrown as
// they are, so both copiers report a setter's failure the same way.
public final class PropertyCopyException extends RuntimeException {

    private PropertyCopyException(Throwable cause) {
        super(cause);
    }

    static RuntimeException propagate(Throwable failure) {
        return switch (failure) {
            case RuntimeException e -> e;
            case Error e -> throw e;
            default -> new PropertyCopyException(failure);
        };
    }
}
