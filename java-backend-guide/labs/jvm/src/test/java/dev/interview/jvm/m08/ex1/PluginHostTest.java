package dev.interview.jvm.m08.ex1;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.m08.ex1.api.Plugin;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Ex08.1: the plugin host, seen from outside. Criterion 3 (the loader itself) is in PluginClassLoaderTest.
class PluginHostTest {

    private static final int GC_ATTEMPTS = 20;
    private static final long WAIT_PER_ATTEMPT_MS = 100;

    @TempDir
    Path dir;

    private final PluginHost host = new PluginHost();
    private final ReferenceQueue<ClassLoader> collected = new ReferenceQueue<>();

    @AfterEach
    void unloadEverything() {
        host.ids().forEach(host::unload);
    }

    @Test
    @DisplayName("Ex08.1 · (1) two plugins bundle different versions of Formatter and each sees its own")
    void eachPluginSeesItsOwnHelperVersion() {
        Plugin upper = host.load("upper", PluginJars.upper(dir));
        Plugin reverse = host.load("reverse", PluginJars.reverse(dir));

        assertThat(upper.transform("abc")).isEqualTo("v1:ABC");
        assertThat(reverse.transform("abc")).isEqualTo("v2:cba");
    }

    @Test
    @DisplayName("Ex08.1 · (1) java.* and the shared API package are parent-first, everything else child-first")
    void delegationOrder() throws Exception {
        ClassLoader loader =
                host.load("upper", PluginJars.upper(dir)).getClass().getClassLoader();

        assertThat(loader.loadClass("java.lang.String")).isSameAs(String.class);
        assertThat(loader.loadClass(Plugin.class.getName())).isSameAs(Plugin.class);
        assertThat(loader.loadClass(PluginJars.FORMATTER).getClassLoader()).isSameAs(loader);
        assertThat(loader.loadClass(PluginJars.UPPER).getClassLoader()).isSameAs(loader);
    }

    @Test
    @DisplayName("Ex08.1 · (2) a plugin is an instance of the host's Plugin; the two Formatters are different classes")
    void sharedApiIsOneClass_helpersAreTwo() throws Exception {
        Plugin upper = host.load("upper", PluginJars.upper(dir));
        Plugin reverse = host.load("reverse", PluginJars.reverse(dir));
        Class<?> upperFormatter = upper.getClass().getClassLoader().loadClass(PluginJars.FORMATTER);
        Class<?> reverseFormatter = reverse.getClass().getClassLoader().loadClass(PluginJars.FORMATTER);

        assertThat(upper).isInstanceOf(Plugin.class);
        assertThat(reverse).isInstanceOf(Plugin.class);
        assertThat(upper.getClass().getInterfaces()).containsExactly(Plugin.class);
        assertThat(upperFormatter.getName()).isEqualTo(reverseFormatter.getName());
        assertThat(upperFormatter).isNotSameAs(reverseFormatter);
        assertThat(upperFormatter.getClassLoader().getName()).isEqualTo("plugin-upper");
        assertThat(reverseFormatter.getClassLoader().getName()).isEqualTo("plugin-reverse");
    }

    @Test
    @DisplayName("Ex08.1 · (4) unload forgets the plugin and closes its loader")
    void unloadForgetsAndCloses() {
        ClassLoader loader =
                host.load("upper", PluginJars.upper(dir)).getClass().getClassLoader();
        String entryFile = PluginJars.UPPER.replace('.', '/') + ".class";
        assertThat(loader.getResource(entryFile)).isNotNull();

        host.unload("upper");

        assertThat(host.ids()).isEmpty();
        assertThatThrownBy(() -> host.plugin("upper"))
                .isInstanceOf(NoSuchElementException.class)
                .hasMessage("no plugin 'upper'");
        assertThat(loader.getResource(entryFile)).isNull();
    }

    @Test
    @DisplayName("Ex08.1 · (4) while loaded the host pins the loader; after unload it is garbage collected")
    void unloadedLoaderIsCollected() throws Exception {
        WeakReference<ClassLoader> loader = loadAndUse("upper", PluginJars.upper(dir));

        assertThat(collectedWithinBound(loader)).isFalse();

        host.unload("upper");
        assertThat(collectedWithinBound(loader)).isTrue();
    }

    @Test
    @DisplayName("Ex08.1 · (4) redeploying an id releases the previous version's loader")
    void redeployReleasesThePreviousLoader() throws Exception {
        WeakReference<ClassLoader> first = loadAndUse("text", PluginJars.upper(dir));

        Plugin second = host.load("text", PluginJars.reverse(dir));

        assertThat(second.transform("abc")).isEqualTo("v2:cba");
        assertThat(host.ids()).containsExactly("text");
        assertThat(collectedWithinBound(first)).isTrue();
    }

    @Test
    @DisplayName(
            "Ex08.1 · (5) a plugin whose initializer throws is reported with its id and cause; others keep working")
    void failingInitializerIsReported() {
        Plugin upper = host.load("upper", PluginJars.upper(dir));

        assertThatThrownBy(() -> host.load("broken", PluginJars.broken(dir)))
                .isInstanceOfSatisfying(
                        PluginLoadException.class, e -> assertThat(e.pluginId()).isEqualTo("broken"))
                .hasMessage("plugin 'broken' failed to load: java.lang.IllegalStateException: licence key missing")
                .cause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("licence key missing");

        assertThat(host.ids()).containsExactly("upper");
        assertThat(upper.transform("ok")).isEqualTo("v1:OK");
        assertThat(host.plugin("upper").transform("still")).isEqualTo("v1:STILL");
    }

    @Test
    @DisplayName("Ex08.1 · (5) a failed redeploy keeps the version that was running")
    void failedRedeployKeepsTheRunningVersion() {
        host.load("text", PluginJars.upper(dir));

        assertThatThrownBy(() -> host.load("text", PluginJars.broken(dir)))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageStartingWith("plugin 'text' failed to load");

        assertThat(host.plugin("text").transform("abc")).isEqualTo("v1:ABC");
    }

    @Test
    @DisplayName("Ex08.1 · (5) an entry class that is not a Plugin, or a JAR without one, is reported the same way")
    void unusableJarsAreReported() {
        assertThatThrownBy(() -> host.load("odd", PluginJars.notAPlugin(dir)))
                .isInstanceOf(PluginLoadException.class)
                .hasMessage("plugin 'odd' failed to load: java.lang.ClassCastException: class com.acme.odd.NotAPlugin")
                .cause()
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> host.load("nameless", PluginJars.withoutEntryClass(dir)))
                .isInstanceOf(PluginLoadException.class)
                .hasMessage("plugin 'nameless' failed to load: java.lang.IllegalArgumentException:"
                        + " no Plugin-Class attribute in nameless.jar");

        assertThat(host.ids()).isEmpty();
    }

    // Loads and calls the plugin, so its helper class is loaded too, and returns only a weak reference to the
    // loader: no local variable of the calling test can keep it reachable.
    private WeakReference<ClassLoader> loadAndUse(String id, Path jar) {
        Plugin plugin = host.load(id, jar);
        assertThat(plugin.transform("x")).isNotBlank();
        return new WeakReference<>(plugin.getClass().getClassLoader(), collected);
    }

    private boolean collectedWithinBound(WeakReference<ClassLoader> loader) throws InterruptedException {
        for (int attempt = 0; attempt < GC_ATTEMPTS && !loader.refersTo(null); attempt++) {
            System.gc();
            collected.remove(WAIT_PER_ATTEMPT_MS);
        }
        return loader.refersTo(null);
    }
}
