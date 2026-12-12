package dev.interview.jvm.m10.s08;

// The object graph of §8's diagram: a static registry caches two sessions in a HashMap, each session holds a
// 10,000-byte
// payload, and a request thread is still using the second session. Sizes are model numbers, chosen to read easily.
record SessionCacheHeap(
        HeapGraph graph,
        int registry,
        int map,
        int table,
        int node1,
        int node2,
        int session1,
        int session2,
        int payload1,
        int payload2,
        int thread) {

    static SessionCacheHeap build() {
        var g = new HeapGraph();
        int registry = g.add("SessionRegistry (static)", 16);
        int map = g.add("HashMap", 48);
        int table = g.add("HashMap$Node[]", 80);
        int node1 = g.add("HashMap$Node #1", 32);
        int node2 = g.add("HashMap$Node #2", 32);
        int session1 = g.add("Session #1", 24);
        int session2 = g.add("Session #2", 24);
        int payload1 = g.add("byte[] #1", 10_000);
        int payload2 = g.add("byte[] #2", 10_000);
        int thread = g.add("Thread http-1", 120);
        g.root(registry).root(thread);
        g.ref(registry, map).ref(map, table).ref(table, node1).ref(table, node2);
        g.ref(node1, session1).ref(node2, session2).ref(session1, payload1).ref(session2, payload2);
        g.ref(thread, session2);
        return new SessionCacheHeap(
                g, registry, map, table, node1, node2, session1, session2, payload1, payload2, thread);
    }
}
