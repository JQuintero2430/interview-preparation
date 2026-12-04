package dev.interview.jvm.m08.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// JEP 371: a hidden class is defined from bytes through a Lookup, used through that Lookup, and cannot be found
// by name. The classes behind lambdas are hidden classes too.
class HiddenClassTest {

    @Test
    @DisplayName("M08 §7 · a hidden class is used through its Lookup and cannot be found by name")
    void hiddenClass_notDiscoverableByName() throws Throwable {
        MethodHandles.Lookup lookup = HiddenClassFactory.define("generated at run time");
        Class<?> hidden = lookup.lookupClass();
        MethodHandle greeting = lookup.findStatic(hidden, "greeting", MethodType.methodType(String.class));

        assertThat(hidden.isHidden()).isTrue();
        assertThat(hidden.getName()).startsWith(HiddenClassFactory.NAME + "/");
        assertThat((String) greeting.invokeExact()).isEqualTo("generated at run time");
        assertThatThrownBy(() -> Class.forName(hidden.getName())).isInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName(HiddenClassFactory.NAME)).isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    @DisplayName("M08 §7 · defining the same bytes twice gives two different hidden classes")
    void hiddenClass_eachDefinitionIsNew() throws IllegalAccessException {
        Class<?> first = HiddenClassFactory.define("a").lookupClass();
        Class<?> second = HiddenClassFactory.define("a").lookupClass();

        assertThat(first).isNotSameAs(second);
        assertThat(first.getName()).isNotEqualTo(second.getName());
    }

    @Test
    @DisplayName("M08 §7 · the class behind a lambda is a hidden class")
    void lambdaClass_isHidden() {
        Supplier<String> lambda = () -> "x";

        assertThat(lambda.getClass().isHidden()).isTrue();
    }
}
