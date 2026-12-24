package dev.interview.concurrency.m12.s09;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

// M12 §9: an in-process event bus whose listener list is read on every publish and changed rarely. The list is a
// CopyOnWriteArrayList: publish iterates a snapshot without taking any lock, so a listener may subscribe or
// unsubscribe (from inside a callback or from another thread) without a ConcurrentModificationException, and the
// change takes effect from the next event. Each subscribe or unsubscribe copies the array, which is cheap only
// because listeners are few and change rarely.
public final class EventBus<E> {

    private final List<Consumer<? super E>> listeners = new CopyOnWriteArrayList<>();

    public Subscription subscribe(Consumer<? super E> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    // Returns how many listeners received the event: those in the snapshot taken when the loop started.
    public int publish(E event) {
        int delivered = 0;
        for (Consumer<? super E> listener : listeners) {
            listener.accept(event);
            delivered++;
        }
        return delivered;
    }

    public int listenerCount() {
        return listeners.size();
    }

    @FunctionalInterface
    public interface Subscription {
        void cancel();
    }
}
