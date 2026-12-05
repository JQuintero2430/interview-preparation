package dev.interview.jvm.m08.ex1;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Ex08.1 criterion 3: the loader changes where classes come from, never how loadClass locks and caches.
class PluginClassLoaderTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("Ex08.1 · (3) PluginClassLoader overrides findClass only and is registered as parallel capable")
    void overridesFindClassOnly() throws Exception {
        assertThat(Arrays.stream(PluginClassLoader.class.getDeclaredMethods()).map(Method::getName))
                .contains("findClass")
                .doesNotContain("loadClass");
        try (PluginClassLoader loader = new PluginClassLoader("upper", PluginJars.upper(dir))) {
            assertThat(loader.isRegisteredAsParallelCapable()).isTrue();
        }
    }

    @RepeatedTest(20)
    @DisplayName("Ex08.1 · (3) two threads loading the same class at once get the same Class object")
    void concurrentLoadsAgree() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (PluginClassLoader loader = new PluginClassLoader("upper", PluginJars.upper(dir));
                ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Class<?>> first = pool.submit(() -> loadAfter(start, loader));
            Future<Class<?>> second = pool.submit(() -> loadAfter(start, loader));

            Class<?> a = first.get(10, TimeUnit.SECONDS);
            Class<?> b = second.get(10, TimeUnit.SECONDS);
            assertThat(a).isSameAs(b);
            assertThat(a.getClassLoader()).isSameAs(loader);
        }
    }

    private static Class<?> loadAfter(CyclicBarrier start, ClassLoader loader) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        return loader.loadClass(PluginJars.FORMATTER);
    }
}
