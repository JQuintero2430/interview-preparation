package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLClassLoader;
import java.sql.Connection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The three built-in loaders since Java 9 (JEP 261): bootstrap (null in the API), platform and application.
class BuiltinLoadersTest {

    @Test
    @DisplayName("M08 §5 · java.base classes report the bootstrap loader as null, java.sql the platform loader")
    void definingLoaders_dependOnTheModule() {
        assertThat(String.class.getClassLoader()).isNull();
        assertThat(Connection.class.getClassLoader()).isSameAs(ClassLoader.getPlatformClassLoader());
        assertThat(BuiltinLoadersTest.class.getClassLoader()).isSameAs(ClassLoader.getSystemClassLoader());
    }

    @Test
    @DisplayName("M08 §5 · the built-in loaders are named app and platform, and the app loader is not a URLClassLoader")
    void builtinLoaders_haveNamesAndInternalTypes() {
        ClassLoader app = ClassLoader.getSystemClassLoader();

        assertThat(app.getName()).isEqualTo("app");
        assertThat(ClassLoader.getPlatformClassLoader().getName()).isEqualTo("platform");
        assertThat(app.getClass().getName()).isEqualTo("jdk.internal.loader.ClassLoaders$AppClassLoader");
        assertThat(app).isNotInstanceOf(URLClassLoader.class);
    }

    @Test
    @DisplayName("M08 §5 · the app loader hands a java.sql class to the platform loader that defines its module")
    void appLoader_delegatesByModule() throws ClassNotFoundException {
        Class<?> viaApp = ClassLoader.getSystemClassLoader().loadClass("java.sql.Connection");

        assertThat(viaApp).isSameAs(Connection.class);
        assertThat(viaApp.getClassLoader()).isSameAs(ClassLoader.getPlatformClassLoader());
        assertThat(viaApp.getModule().getName()).isEqualTo("java.sql");
    }
}
