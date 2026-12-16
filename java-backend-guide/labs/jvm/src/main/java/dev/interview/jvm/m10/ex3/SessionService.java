package dev.interview.jvm.m10.ex3;

// What the checkout service does per request, as far as memory is concerned: open a session for the request and keep
// what it needs afterwards. Two implementations are contrasted: the shipped LeakySessionService and the
// FixedSessionService of the worked solution.
public interface SessionService {

    void handle(long requestId);

    // Sessions the service still holds.
    int openSessions();
}
