package dev.interview.concurrency.m12.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import java.lang.invoke.WrongMethodTypeException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §6: access mode methods are signature polymorphic. javac records the static types of each call site, so every
// call below compiles (this class is the proof), and the VarHandle checks them against its access mode type when the
// call runs.
class CallSiteTypesTest {

    static final class Probe {
        volatile int count;
        String name;
    }

    private static final VarHandle COUNT;
    private static final VarHandle NAME;

    static {
        try {
            COUNT = MethodHandles.lookup().findVarHandle(Probe.class, "count", int.class);
            NAME = MethodHandles.lookup().findVarHandle(Probe.class, "name", String.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Test
    @DisplayName("M12 §6 · the access mode type of compareAndSet is (receiver, expected, new)boolean")
    void accessModeTypeIsTheSignature() {
        assertThat(COUNT.accessModeType(AccessMode.COMPARE_AND_SET).toString()).isEqualTo("(Probe,int,int)boolean");
        assertThat(COUNT.varType()).isEqualTo(int.class);
        assertThat(COUNT.coordinateTypes()).containsExactly(Probe.class);
    }

    @Test
    @DisplayName("M12 §6 · a call site with the wrong static types compiles and fails at run time")
    void wrongArgumentTypesFailAtRunTime() {
        Probe probe = new Probe();

        assertThatThrownBy(() -> {
                    boolean swapped = COUNT.compareAndSet(probe, 0L, 1L);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage(
                        "cannot convert MethodHandle(VarHandle,Probe,int,int)boolean to (VarHandle,Probe,long,long)boolean");
        assertThat(probe.count).isZero();
    }

    @Test
    @DisplayName("M12 §6 · a reference argument that does not cast to the variable type throws ClassCastException")
    void failedReferenceCastThrowsClassCastException() {
        Probe probe = new Probe();
        Object notAString = 42;

        assertThatThrownBy(() -> NAME.set(probe, notAString))
                .isInstanceOf(ClassCastException.class)
                .hasMessage("Cannot cast java.lang.Integer to java.lang.String");
        assertThat(probe.name).isNull();
    }

    @Test
    @DisplayName("M12 §6 · by default a call site is adapted like MethodHandle.invoke: widening works, narrowing fails")
    void defaultBehaviorAdaptsLikeInvoke() {
        Probe probe = new Probe();
        probe.count = 5;

        long widened = (long) COUNT.get(probe);

        assertThat(widened).isEqualTo(5L);
        assertThatThrownBy(() -> {
                    short narrowed = (short) COUNT.get(probe);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("cannot convert MethodHandle(VarHandle,Probe)int to (VarHandle,Probe)short");
    }

    @Test
    @DisplayName("M12 §6 · with invoke-exact behavior the call site must match the access mode type exactly")
    void invokeExactBehaviorRejectsAnyAdaptation() {
        Probe probe = new Probe();
        VarHandle exact = COUNT.withInvokeExactBehavior();

        assertThat(exact.hasInvokeExactBehavior()).isTrue();
        assertThat((int) exact.getAndAdd(probe, 1)).isZero();
        assertThatThrownBy(() -> {
                    long widened = (long) exact.get(probe);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("handle's method type (Probe)int but found (Probe)long");
        assertThatThrownBy(() -> {
                    exact.getAndAdd(probe, 1);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("handle's method type (Probe,int)int but found (Probe,int)void");
        assertThat(probe.count).isEqualTo(1);
    }

    @Test
    @DisplayName("M12 §6 · a statement call drops the result by default, so getAndAdd works without a cast")
    void statementCallDropsTheResult() {
        Probe probe = new Probe();

        COUNT.getAndAdd(probe, 1);

        assertThat(probe.count).isEqualTo(1);
    }
}
