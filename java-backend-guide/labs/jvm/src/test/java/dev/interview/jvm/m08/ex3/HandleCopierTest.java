package dev.interview.jvm.m08.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.ex3.CopyFixtures.Credentials;
import dev.interview.jvm.m08.ex3.CopyFixtures.CredentialsForm;
import dev.interview.jvm.m08.ex3.CopyFixtures.Order;
import dev.interview.jvm.m08.ex3.CopyFixtures.OrderForm;
import dev.interview.jvm.m08.s05.InMemoryClassLoader;
import dev.interview.jvm.m08.support.InitLog;
import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.invoke.MethodHandle;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HandleCopierTest {

    private static final int GC_ATTEMPTS = 20;
    private static final long WAIT_PER_ATTEMPT_MS = 100;

    // A plugin's own record and bean, compiled in memory so that they can live in a loader the test discards.
    private static final Map<String, byte[]> PLUGIN_TYPES = InMemoryCompiler.compile(Map.of(
                    "plugin/Point", "package plugin; public record Point(int x, int y) {}",
                    "plugin/PointForm", """
                    package plugin;
                    public class PointForm {
                        private int x;
                        private int y;
                        public void setX(int x) { this.x = x; }
                        public void setY(int y) { this.y = y; }
                        public String toString() { return x + "," + y; }
                    }
                    """))
            .classes();

    // A target bean whose initializer and constructor write to InitLog, to show when each one runs.
    private static final Map<String, byte[]> LOGGED_FORM = InMemoryCompiler.compile(
                    Map.of("forms/AuditForm", """
                    package forms;
                    import dev.interview.jvm.m08.support.InitLog;
                    public class AuditForm {
                        static { InitLog.record("AuditForm.<clinit>"); }
                        private String user;
                        public AuditForm() { InitLog.record("AuditForm.<init>"); }
                        public void setUser(String user) { this.user = user; }
                        public String getUser() { return user; }
                    }
                    """), InitLog.compilerOptions())
            .classes();

    private final HandleCopier copier = new HandleCopier();
    private final ReferenceQueue<ClassLoader> collected = new ReferenceQueue<>();

    @BeforeEach
    void resetLog() {
        InitLog.reset();
    }

    @Test
    @DisplayName(
            "Ex08.3 · (2) one plan per type pair: a constructor handle and one (Object,Object)void step per property")
    void planIsBuiltOncePerPair() {
        CopyPlan plan = copier.plan(Order.class, OrderForm.class);

        assertThat(copier.plan(Order.class, OrderForm.class)).isSameAs(plan);
        assertThat(plan.factory().type().toString()).isEqualTo("()Object");
        assertThat(plan.steps()).hasSize(5);
        for (MethodHandle step : plan.steps()) {
            assertThat(step.type().toString()).isEqualTo("(Object,Object)void");
            assertThat(step.type().toMethodDescriptorString()).isEqualTo("(Ljava/lang/Object;Ljava/lang/Object;)V");
        }
        assertThat(plan.report().skipped()).containsExactly("internalId");
    }

    @Test
    @DisplayName("Ex08.3 · (2) the plan cache does not keep a discarded plugin loader reachable")
    void cacheDoesNotPinPluginTypes() throws Exception {
        WeakReference<ClassLoader> loader = copyPluginPoint();

        assertThat(collectedWithinBound(loader)).isTrue();
    }

    @Test
    @DisplayName("Ex08.3 · (2) by contrast, a HashMap keyed by the plugin's class pins the loader until cleared")
    void hashMapCachePinsPluginTypes() throws Exception {
        Map<Class<?>, CopyPlan> mapCache = new HashMap<>();
        WeakReference<ClassLoader> loader = copyPluginPointInto(mapCache);

        assertThat(collectedWithinBound(loader)).isFalse();

        mapCache.clear();
        assertThat(collectedWithinBound(loader)).isTrue();
    }

    @Test
    @DisplayName("Ex08.3 · (5) the target class is initialized when the plan is built, not when it is loaded")
    void targetIsInitializedAtPlanTime() throws ClassNotFoundException {
        Class<?> formType =
                new InMemoryClassLoader("forms", LOGGED_FORM, getClass().getClassLoader()).loadClass("forms.AuditForm");
        HandleCopier fresh = new HandleCopier();
        assertThat(InitLog.events()).isEmpty();

        fresh.plan(Credentials.class, formType);
        assertThat(InitLog.events()).containsExactly("AuditForm.<clinit>");

        Object form = fresh.copy(new Credentials("ana", "s3cret"), formType).target();
        assertThat(InitLog.events()).containsExactly("AuditForm.<clinit>", "AuditForm.<init>");
        assertThat(form.getClass()).isSameAs(formType);
    }

    @Test
    @DisplayName("Ex08.3 · (5) a private setter is reported as skipped and never called")
    void privateSetterIsReportedNotUsed() {
        for (PropertyCopier each : new PropertyCopier[] {new ReflectiveCopier(), copier}) {
            CopyResult<CredentialsForm> result = each.copy(new Credentials("ana", "s3cret"), CredentialsForm.class);

            assertThat(result.target().getUser()).isEqualTo("ana");
            assertThat(result.target().getSecret()).isNull();
            assertThat(result.report().copied()).containsExactly("user");
            assertThat(result.report().skipped()).containsExactly("secret");
        }
    }

    // Loads the plugin's types in a fresh loader, copies one record, checks the result, and returns only a weak
    // reference to the loader, so no local variable of the test method keeps the plugin reachable.
    private WeakReference<ClassLoader> copyPluginPoint() throws ReflectiveOperationException {
        ClassLoader loader =
                new InMemoryClassLoader("plugin", PLUGIN_TYPES, getClass().getClassLoader());
        Class<?> pointType = loader.loadClass("plugin.Point");
        Record point = (Record) pointType.getConstructor(int.class, int.class).newInstance(3, 4);

        Object form = copier.copy(point, loader.loadClass("plugin.PointForm")).target();

        assertThat(form).hasToString("3,4");
        return new WeakReference<>(loader, collected);
    }

    // The same plugin types, with the plan also kept in a map that the test owns, keyed by the plugin's class.
    private WeakReference<ClassLoader> copyPluginPointInto(Map<Class<?>, CopyPlan> mapCache)
            throws ReflectiveOperationException {
        ClassLoader loader =
                new InMemoryClassLoader("plugin", PLUGIN_TYPES, getClass().getClassLoader());
        Class<? extends Record> pointType = loader.loadClass("plugin.Point").asSubclass(Record.class);
        mapCache.put(pointType, copier.plan(pointType, loader.loadClass("plugin.PointForm")));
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
