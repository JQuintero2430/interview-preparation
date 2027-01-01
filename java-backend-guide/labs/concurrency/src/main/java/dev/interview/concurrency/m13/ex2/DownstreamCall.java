package dev.interview.concurrency.m13.ex2;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

// One call to a downstream client (Ex13.2), and the means to stop it. The client is called on the page executor, so
// a client that blocks inside its call method holds a page thread, not the caller, and the three calls still start
// together. A timeout or a failed page completes only our own futures; the client's future, and the work behind
// it, would go on (M13 §9: cancellation does not travel upstream). stopWhenDone closes that gap: once the part
// that uses this call has settled, the client's future is cancelled, which stops the work if the client made its
// future cancelable.
final class DownstreamCall<T> {

    private final PagePart part;
    private final PageStages stages;
    private final CompletableFuture<CompletableFuture<T>> started;
    private final CompletableFuture<T> answer;

    private DownstreamCall(PagePart part, PageStages stages, CompletableFuture<CompletableFuture<T>> started) {
        this.part = part;
        this.stages = stages;
        this.started = started;
        this.answer = started.thenCompose(Function.identity()); // a relay only: no code of ours runs here
    }

    static <T> DownstreamCall<T> start(PagePart part, Supplier<CompletableFuture<T>> client, PageStages stages) {
        return new DownstreamCall<>(part, stages, stages.supply(part.label() + ":call", client));
    }

    PagePart part() {
        return part;
    }

    // Our own future for the client's answer: timeouts may complete it without touching the client's future.
    CompletableFuture<T> answer() {
        return answer;
    }

    // Cancels the client's future once settled completes, however it completes: a no-op for a call that has
    // answered, and, for a call the executor has not made yet, a cancel right after the client returns its future.
    void stopWhenDone(CompletableFuture<?> settled) {
        stages.whenDone(settled, part.label() + ":stop", () -> started.thenAccept(future -> future.cancel(true)));
    }
}
