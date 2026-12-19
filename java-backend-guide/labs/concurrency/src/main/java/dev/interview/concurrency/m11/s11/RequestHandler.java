package dev.interview.concurrency.m11.s11;

// One step of request handling (M11 §11). Filters are decorators: they wrap the next handler and add behavior around
// the call, the way a servlet filter or an interceptor wraps a controller.
@FunctionalInterface
public interface RequestHandler {

    String handle(Request request);
}
