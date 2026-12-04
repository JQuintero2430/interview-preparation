package dev.interview.jvm.m08.s07;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Method handles for Invoice, looked up once and kept in static final fields: the access check happens here, when
// each handle is created, and a handle in a static final field is a constant the JIT can fold (JEP 416).
public final class InvoiceHandles {

    public static final MethodHandle ADD_LINE =
            find(MethodHandles.lookup(), "addLine", MethodType.methodType(long.class, int.class, long.class));

    // InvoiceHandles and Invoice are in the same module, so privateLookupIn returns a lookup with private access to
    // Invoice; no setAccessible is involved.
    public static final MethodHandle AUDIT_TAG =
            find(privateLookupInInvoice(), "auditTag", MethodType.methodType(String.class));

    private InvoiceHandles() {}

    public static long addLine(Invoice invoice, int quantity, long unitCents) throws Throwable {
        return (long) ADD_LINE.invokeExact(invoice, quantity, unitCents);
    }

    private static MethodHandles.Lookup privateLookupInInvoice() {
        try {
            return MethodHandles.privateLookupIn(Invoice.class, MethodHandles.lookup());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MethodHandle find(MethodHandles.Lookup lookup, String name, MethodType type) {
        try {
            return lookup.findVirtual(Invoice.class, name, type);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
