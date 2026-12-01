package dev.interview.javalanguage.m07.ex2;

// The evaluator's domain failure: callers catch this one type, and an arithmetic overflow keeps
// its ArithmeticException as the cause instead of leaking it as the exception callers must know.
public final class EvaluationException extends RuntimeException {

    private EvaluationException(String message, Throwable cause) {
        super(message, cause);
    }

    static EvaluationException unknownVariable(String name) {
        return new EvaluationException("unknown variable '" + name + "'", null);
    }

    static EvaluationException overflow(Expr at, ArithmeticException cause) {
        return new EvaluationException("long overflow in " + Printer.show(at), cause);
    }
}
