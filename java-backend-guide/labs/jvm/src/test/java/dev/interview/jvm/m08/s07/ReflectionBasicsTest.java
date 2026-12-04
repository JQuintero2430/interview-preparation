package dev.interview.jvm.m08.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The Class object as reflection's entry point: obtaining it, reading members, and calling them with Method.invoke.
class ReflectionBasicsTest {

    @Test
    @DisplayName("M08 §7 · getClass, a class literal and Class.forName return the same Class object")
    void threeWays_sameClassObject() throws ClassNotFoundException {
        Class<?> fromInstance = new Invoice("acme").getClass();
        Class<?> fromLiteral = Invoice.class;
        Class<?> fromName = Class.forName("dev.interview.jvm.m08.s07.Invoice");

        assertThat(fromInstance).isSameAs(fromLiteral).isSameAs(fromName);
    }

    @Test
    @DisplayName("M08 §7 · introspection reads modifiers, generic return types and record components")
    void introspection_readsDeclarations() throws NoSuchMethodException {
        Method auditTag = Invoice.class.getDeclaredMethod("auditTag");
        Method tags = Invoice.class.getMethod("tags");
        RecordComponent[] components = Line.class.getRecordComponents();

        assertThat(Modifier.isPrivate(auditTag.getModifiers())).isTrue();
        assertThat(tags.getReturnType()).isEqualTo(java.util.List.class);
        assertThat(tags.getGenericReturnType().getTypeName()).isEqualTo("java.util.List<java.lang.String>");
        assertThat(Arrays.stream(components).map(RecordComponent::getName)).containsExactly("sku", "quantity");
        assertThat(components[1].getType()).isEqualTo(int.class);
    }

    @Test
    @DisplayName("M08 §7 · getDeclaredMethods returns a fresh array of fresh Method objects on each call")
    void getDeclaredMethods_returnsCopies() throws NoSuchMethodException {
        Method[] first = Invoice.class.getDeclaredMethods();
        Method[] second = Invoice.class.getDeclaredMethods();
        Method one = Invoice.class.getDeclaredMethod("auditTag");
        Method other = Invoice.class.getDeclaredMethod("auditTag");

        assertThat(first).isNotSameAs(second).containsExactlyInAnyOrder(second);
        assertThat(one).isEqualTo(other).isNotSameAs(other);

        one.setAccessible(true);
        assertThat(one.canAccess(new Invoice("acme"))).isTrue();
        assertThat(other.canAccess(new Invoice("acme"))).isFalse();
    }

    @Test
    @DisplayName("M08 §7 · reflection boxes primitive arguments and results")
    void invoke_boxesArgumentsAndResult() throws ReflectiveOperationException {
        Method addLine = Invoice.class.getMethod("addLine", int.class, long.class);

        Object result = addLine.invoke(new Invoice("acme"), 2, 150);

        assertThat(result).isInstanceOf(Long.class).isEqualTo(300L);
        assertThat(addLine.getParameterTypes()).containsExactly(int.class, long.class);
    }

    @Test
    @DisplayName("M08 §7 · Method.invoke rejects a null or a String for a primitive parameter at call time")
    void invoke_rejectsWrongArgumentsAtCallTime() throws NoSuchMethodException {
        Method addLine = Invoice.class.getMethod("addLine", int.class, long.class);
        Invoice invoice = new Invoice("acme");

        assertThatThrownBy(() -> addLine.invoke(invoice, null, 150L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addLine.invoke(invoice, "2", 150L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("argument type mismatch");
        assertThatThrownBy(() -> addLine.invoke(invoice, 2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("wrong number of arguments: 1 expected: 2");
    }

    @Test
    @DisplayName("M08 §7 · Method.invoke wraps the target's exception in InvocationTargetException")
    void invoke_wrapsTargetException() throws NoSuchMethodException {
        Method cancel = Invoice.class.getMethod("cancel");

        assertThatThrownBy(() -> cancel.invoke(new Invoice("acme")))
                .isInstanceOf(InvocationTargetException.class)
                .hasMessage(null)
                .cause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("invoice for acme is already paid");
    }

    @Test
    @DisplayName("M08 §7 · Method.invoke runs through a method-handle accessor (JEP 416)")
    void invoke_runsThroughMethodHandleAccessor() throws NoSuchMethodException {
        Method cancel = Invoice.class.getMethod("cancel");

        Throwable target = catchCause(() -> cancel.invoke(new Invoice("acme")));

        assertThat(Arrays.stream(target.getStackTrace()).map(StackTraceElement::getClassName))
                .contains("jdk.internal.reflect.DirectMethodHandleAccessor")
                .noneMatch(
                        name -> name.contains("NativeMethodAccessorImpl") || name.contains("GeneratedMethodAccessor"));
    }

    private static Throwable catchCause(ReflectiveCall call) {
        try {
            call.run();
        } catch (InvocationTargetException e) {
            return e.getCause();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("no exception");
    }

    @FunctionalInterface
    private interface ReflectiveCall {
        void run() throws ReflectiveOperationException;
    }
}
