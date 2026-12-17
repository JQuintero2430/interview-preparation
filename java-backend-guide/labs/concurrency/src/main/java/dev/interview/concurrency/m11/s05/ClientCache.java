package dev.interview.concurrency.m11.s05;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

// A lazily filled cache of expensive clients, one per endpoint (M11 §5). getCheckThenAct shows the bug: several
// threads can find the key absent and each create a client; the last put wins and the other clients are leaked.
// get() makes the check and the creation one atomic map operation.
public final class ClientCache<C> {

    private final ConcurrentMap<String, C> clients = new ConcurrentHashMap<>();
    private final Function<String, C> factory;

    public ClientCache(Function<String, C> factory) {
        this.factory = factory;
    }

    public C getCheckThenAct(String endpoint) {
        C client = clients.get(endpoint);
        if (client == null) { // check
            client = factory.apply(endpoint); // act: other threads may be creating their own client right now
            clients.put(endpoint, client);
        }
        return client;
    }

    public C get(String endpoint) {
        // One atomic map operation: the factory runs once for an absent key, and every caller gets that client.
        return clients.computeIfAbsent(endpoint, factory);
    }

    public int size() {
        return clients.size();
    }
}
