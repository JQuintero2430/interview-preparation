package dev.interview.jvm.m08.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.Method;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Java access control under reflection: checked when Method.invoke is called, suppressed by setAccessible, and
// bounded by modules (a package that is not open) and by non-modifiable final fields.
class AccessChecksTest {

    @Test
    @DisplayName("M08 §7 · finding a private method succeeds; Method.invoke checks access on the call")
    void privateMethod_checkedAtCallTime() throws ReflectiveOperationException {
        Method auditTag = Invoice.class.getDeclaredMethod("auditTag");
        Invoice invoice = new Invoice("acme");

        assertThatThrownBy(() -> auditTag.invoke(invoice))
                .isInstanceOf(IllegalAccessException.class)
                .hasMessage("class dev.interview.jvm.m08.s07.AccessChecksTest cannot access a member of class"
                        + " dev.interview.jvm.m08.s07.Invoice with modifiers \"private\"");

        auditTag.setAccessible(true);
        assertThat(auditTag.invoke(invoice)).isEqualTo("audit:acme");
    }

    @Test
    @DisplayName(
            "M08 §7 · setAccessible throws and trySetAccessible returns false on a package java.base does not open")
    void closedPackage_cannotBeOpenedByReflection() throws NoSuchFieldException {
        Field value = String.class.getDeclaredField("value");

        assertThatThrownBy(() -> value.setAccessible(true))
                .isInstanceOf(InaccessibleObjectException.class)
                .hasMessageStartingWith("Unable to make field private final byte[] java.lang.String.value accessible:"
                        + " module java.base does not \"opens java.lang\" to unnamed module");
        assertThat(value.trySetAccessible()).isFalse();
    }

    @Test
    @DisplayName("M08 §7 · setAccessible allows writing a final instance field of a class, but not of a record")
    void finalFields_classWritableRecordNot() throws ReflectiveOperationException {
        Field customer = Invoice.class.getDeclaredField("customer");
        customer.setAccessible(true);
        Invoice invoice = new Invoice("acme");

        customer.set(invoice, "globex");
        assertThat(invoice.customer()).isEqualTo("globex");

        Field sku = Line.class.getDeclaredField("sku");
        sku.setAccessible(true);
        Line line = new Line("A-1", 2);
        assertThat(sku.get(line)).isEqualTo("A-1");
        assertThatThrownBy(() -> sku.set(line, "B-2")).isInstanceOf(IllegalAccessException.class);
        assertThat(line.sku()).isEqualTo("A-1");
    }
}
