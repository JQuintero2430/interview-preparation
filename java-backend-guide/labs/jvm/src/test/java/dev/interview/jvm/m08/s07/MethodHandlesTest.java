package dev.interview.jvm.m08.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.WrongMethodTypeException;
import java.lang.reflect.Method;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// MethodHandles: typed, access-checked once at lookup, and invoked without boxing or exception wrapping when the
// call site's type matches.
class MethodHandlesTest {

    private static final MethodType ADD_LINE_TYPE = MethodType.methodType(long.class, int.class, long.class);

    @Test
    @DisplayName("M08 §7 · invokeExact requires the exact type; invoke adapts it with asType")
    void invokeExact_requiresExactType() throws Throwable {
        MethodHandle addLine = InvoiceHandles.ADD_LINE;
        Invoice invoice = new Invoice("acme");

        long total = (long) addLine.invokeExact(invoice, 2, 150L);
        assertThat(total).isEqualTo(300L);
        assertThat(addLine.type().toString()).isEqualTo("(Invoice,int,long)long");

        assertThatThrownBy(() -> {
                    Object boxed = addLine.invokeExact(invoice, 2, 150L);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("handle's method type (Invoice,int,long)long but found (Invoice,int,long)Object");
        assertThatThrownBy(() -> {
                    long widened = (long) addLine.invokeExact(invoice, 2, 150);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("handle's method type (Invoice,int,long)long but found (Invoice,int,int)long");

        Object adapted = addLine.invoke(invoice, 2, 150);
        assertThat(adapted).isEqualTo(600L);
    }

    @Test
    @DisplayName("M08 §7 · a MethodHandle throws the target's exception unwrapped")
    void methodHandle_doesNotWrapExceptions() throws ReflectiveOperationException {
        MethodHandle cancel =
                MethodHandles.lookup().findVirtual(Invoice.class, "cancel", MethodType.methodType(void.class));

        // A block body makes the call an expression statement, so its symbolic return type is void (JLS §15.12.3).
        assertThatThrownBy(() -> {
                    cancel.invokeExact(new Invoice("acme"));
                })
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("invoice for acme is already paid");
        // An expression body is not an expression statement: the symbolic return type is Object, and the type check
        // fails before the method runs.
        assertThatThrownBy(() -> cancel.invokeExact(new Invoice("acme")))
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("handle's method type (Invoice)void but found (Invoice)Object");
    }

    @Test
    @DisplayName("M08 §7 · access is checked when the handle is created, not when it is invoked")
    void access_checkedAtLookupTime() throws Throwable {
        MethodHandles.Lookup mine = MethodHandles.lookup();

        assertThatThrownBy(() -> mine.findVirtual(Invoice.class, "auditTag", MethodType.methodType(String.class)))
                .isInstanceOf(IllegalAccessException.class)
                .hasMessage("no such method: dev.interview.jvm.m08.s07.Invoice.auditTag()String/invokeVirtual");

        String tag = (String) InvoiceHandles.AUDIT_TAG.invokeExact(new Invoice("acme"));
        assertThat(tag).isEqualTo("audit:acme");
    }

    @Test
    @DisplayName("M08 §7 · a private method is reachable through privateLookupIn within the same module")
    void privateLookupIn_sameModuleOnly() throws Throwable {
        MethodHandles.Lookup invoiceLookup = MethodHandles.privateLookupIn(Invoice.class, MethodHandles.lookup());
        MethodHandle auditTag =
                invoiceLookup.findVirtual(Invoice.class, "auditTag", MethodType.methodType(String.class));

        assertThat(invoiceLookup.hasFullPrivilegeAccess()).isTrue();
        assertThat((String) auditTag.invokeExact(new Invoice("acme"))).isEqualTo("audit:acme");
        assertThatThrownBy(() -> MethodHandles.privateLookupIn(String.class, MethodHandles.lookup()))
                .isInstanceOf(IllegalAccessException.class)
                .hasMessageContaining("does not open java.lang");
    }

    @Test
    @DisplayName("M08 §7 · unreflect checks access unless the Method's accessible flag is set")
    void unreflect_usesTheMethodsAccess() throws Throwable {
        Method auditTag = Invoice.class.getDeclaredMethod("auditTag");

        assertThatThrownBy(() -> MethodHandles.lookup().unreflect(auditTag)).isInstanceOf(IllegalAccessException.class);

        auditTag.setAccessible(true);
        MethodHandle handle = MethodHandles.lookup().unreflect(auditTag);
        assertThat((String) handle.invokeExact(new Invoice("acme"))).isEqualTo("audit:acme");
    }

    @Test
    @DisplayName("M08 §7 · a static final handle keeps primitive parameter and return types end to end")
    void staticFinalHandle_returnsPrimitive() throws Throwable {
        assertThat(InvoiceHandles.ADD_LINE.type()).isEqualTo(ADD_LINE_TYPE.insertParameterTypes(0, Invoice.class));
        assertThat(InvoiceHandles.addLine(new Invoice("acme"), 3, 100L)).isEqualTo(300L);
    }
}
