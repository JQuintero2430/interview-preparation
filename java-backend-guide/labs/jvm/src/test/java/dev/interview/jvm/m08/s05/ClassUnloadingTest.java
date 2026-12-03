package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// A class is unloadable only when its defining loader is unreachable (JLS §12.7). GC is not deterministic, so
// "collected" is polled with System.gc() under a bound, and "still reachable" holds because a strong path exists.
class ClassUnloadingTest {

    private static final int GC_ATTEMPTS = 20;
    private static final long WAIT_PER_ATTEMPT_MS = 100;
    private static final Map<String, byte[]> PLUGIN =
            InMemoryCompiler.compile(Map.of("PluginListener", """
                    public class PluginListener {
                        private final byte[] state = new byte[1024];
                    }
                    """)).classes();

    private final ReferenceQueue<ClassLoader> collected = new ReferenceQueue<>();

    @AfterEach
    void releaseHostState() {
        PluginRegistry.unregisterAll();
        RequestContext.clear();
    }

    @Test
    @DisplayName("M08 §5 · a loader that nothing references can be collected")
    void unreachableLoader_isCollected() throws Exception {
        WeakReference<ClassLoader> loader = deployPlugin(listener -> {});

        assertThat(collectedWithinBound(loader)).isTrue();
    }

    @Test
    @DisplayName("M08 §5 · one object in a host-owned static registry keeps the whole plugin loader alive")
    void staticRegistry_pinsTheLoader() throws Exception {
        WeakReference<ClassLoader> loader = deployPlugin(PluginRegistry::register);

        assertThat(collectedWithinBound(loader)).isFalse();

        PluginRegistry.unregisterAll();
        assertThat(collectedWithinBound(loader)).isTrue();
    }

    @Test
    @DisplayName("M08 §5 · a ThreadLocal value left on a long-lived thread keeps the plugin loader alive")
    void threadLocalValue_pinsTheLoader() throws Exception {
        WeakReference<ClassLoader> loader = deployPlugin(RequestContext::set);

        assertThat(collectedWithinBound(loader)).isFalse();

        RequestContext.clear();
        assertThat(collectedWithinBound(loader)).isTrue();
    }

    // Loads the plugin in its own loader, hands one instance to the host, and keeps only a weak reference,
    // so no local variable of the test method can keep the loader reachable.
    private WeakReference<ClassLoader> deployPlugin(Consumer<Object> host) throws ReflectiveOperationException {
        ClassLoader loader =
                new InMemoryClassLoader("plugin", PLUGIN, getClass().getClassLoader());
        host.accept(loader.loadClass("PluginListener").getDeclaredConstructor().newInstance());
        return new WeakReference<>(loader, collected);
    }

    private boolean collectedWithinBound(WeakReference<ClassLoader> loader) throws InterruptedException {
        for (int attempt = 0; attempt < GC_ATTEMPTS && !loader.refersTo(null); attempt++) {
            System.gc();
            collected.remove(WAIT_PER_ATTEMPT_MS);
        }
        return loader.refersTo(null);
    }
}
