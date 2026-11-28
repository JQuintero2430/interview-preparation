package dev.interview.javalanguage.m07.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m05.support.ClassFileView;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.constant.ClassDesc;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.AccessFlag;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.SpringProxy;
import org.springframework.aop.framework.AopConfigException;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.framework.ProxyFactory;

// What the class file records for a sealed type (JVMS 25 §4.7.31) and what the JVM enforces when it
// defines a subclass (JVMS 25 §5.3.5), plus the reflection API and the proxy mechanisms that hit the rule.
class SealedRuntimeTest {

    private static final String OPEN_BASE = "public abstract class Base {}";
    private static final String SEALED_BASE =
            "public abstract sealed class Base permits Known {} final class Known extends Base {}";

    private static InMemoryCompiler.Result compile(Map<String, String> sources) {
        var result = InMemoryCompiler.compile(sources, "--release", "25");
        assertThat(result.success()).as("%s", result.diagnostics()).isTrue();
        return result;
    }

    @Test
    @DisplayName("M07 §3 · a sealed class records its permitted subclasses in the class file")
    void sealedClass_recordsPermittedSubclasses() {
        var inferred = compile(Map.of(
                "Shape",
                "sealed interface Shape {} record Circle() implements Shape {}"
                        + " record Square() implements Shape {}"));
        var shape = ClassFileView.of(inferred.classes().get("Shape")).model();
        var circle = ClassFileView.of(inferred.classes().get("Circle")).model();

        var permitted = shape.findAttribute(Attributes.permittedSubclasses()).orElseThrow();
        assertThat(permitted.permittedSubclasses())
                .extracting(ClassEntry::asInternalName)
                .containsExactlyInAnyOrder("Circle", "Square");
        assertThat(shape.flags().has(AccessFlag.FINAL)).isFalse();
        assertThat(circle.findAttribute(Attributes.permittedSubclasses())).isEmpty();
        assertThat(circle.flags().has(AccessFlag.FINAL)).isTrue();
    }

    @Test
    @DisplayName("M07 §3 · getPermittedSubclasses lists the records of a sealed interface")
    void getPermittedSubclasses_listsTheRecords() {
        assertThat(Payment.class.isSealed()).isTrue();
        assertThat(Payment.class.getPermittedSubclasses())
                .containsExactlyInAnyOrder(Card.class, BankTransfer.class, Wallet.class);
        assertThat(Card.class.isSealed()).isFalse();
        assertThat(Wallet.class.isSealed()).isFalse();
        assertThat(Wallet.class.getPermittedSubclasses()).isNull();
        assertThat(String.class.getPermittedSubclasses()).isNull();
    }

    @Test
    @DisplayName("M07 §3 · an enum whose constants have bodies is sealed, a plain enum is not")
    void enumWithConstantBodies_isSealed() throws ClassNotFoundException {
        var result = compile(Map.of(
                "Op", "public enum Op { PLUS { }, MINUS }",
                "Level", "public enum Level { LOW, HIGH }"));
        Class<?> op = result.load("Op");
        Class<?> level = result.load("Level");

        assertThat(op.isSealed()).isTrue();
        assertThat(op.getPermittedSubclasses()).extracting(Class::getName).containsExactly("Op$1");
        assertThat(level.isSealed()).isFalse();
    }

    @Test
    @DisplayName("M07 §3 · defining an unlisted subclass at run time fails")
    void unlistedSubclass_failsAtDefinition() {
        var builtAgainstOpenBase =
                compile(Map.of("Base", OPEN_BASE, "Rogue", "public final class Rogue extends Base {}"));
        var sealedLibrary = compile(Map.of("Base", SEALED_BASE));

        var classPath =
                deploy(sealedLibrary, "Rogue", builtAgainstOpenBase.classes().get("Rogue"));

        assertThatThrownBy(() -> classPath.load("Rogue"))
                .isInstanceOf(IncompatibleClassChangeError.class)
                .hasMessage("Failed listed permitted subclass check: class Rogue is not a permitted subclass of Base");
    }

    @Test
    @DisplayName("M07 §3 · a subclass removed from permits fails at definition, from its old binary")
    void removedPermittedSubclass_failsAtDefinition() {
        var before = compile(Map.of("Base", SEALED_BASE));
        var after = compile(Map.of(
                "Base",
                "public abstract sealed class Base permits Replacement {} final class Replacement extends Base {}"));

        var classPath = deploy(after, "Known", before.classes().get("Known"));

        assertThatThrownBy(() -> classPath.load("Known")).isInstanceOf(IncompatibleClassChangeError.class);
    }

    // The library's new classes plus one binary compiled earlier, as a stale JAR on the class path would be.
    private static InMemoryCompiler.Result deploy(InMemoryCompiler.Result library, String name, byte[] oldBinary) {
        Map<String, byte[]> deployed = new HashMap<>(library.classes());
        deployed.put(name, oldBinary);
        return new InMemoryCompiler.Result(true, List.of(), Map.copyOf(deployed));
    }

    @Test
    @DisplayName("M07 §3 · a JDK dynamic proxy cannot implement a sealed interface")
    void jdkProxy_rejectsSealedInterface() {
        assertThatThrownBy(() -> Proxy.newProxyInstance(
                        Payment.class.getClassLoader(), new Class<?>[] {Payment.class}, (proxy, method, args) -> null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(Payment.class.getName() + " is a sealed interface");
    }

    @Test
    @DisplayName("M07 §3 · Spring leaves a sealed interface out of a JDK proxy")
    void springJdkProxy_dropsTheSealedInterface() {
        var factory = new ProxyFactory();
        factory.setTarget(new Card("4242", 1_000));
        factory.addInterface(Payment.class);

        Object proxy = factory.getProxy();

        assertThat(Proxy.isProxyClass(proxy.getClass())).isTrue();
        assertThat(proxy).isNotInstanceOf(Payment.class).isInstanceOf(SpringProxy.class);
        assertThatThrownBy(() -> AopProxyUtils.completeJdkProxyInterfaces(Payment.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(Payment.class.getName() + " must be a non-sealed interface");
    }

    static class OpenAccount {
        public String tier() {
            return "standard";
        }
    }

    static sealed class SealedAccount permits PremiumAccount {
        public String tier() {
            return "standard";
        }
    }

    static final class PremiumAccount extends SealedAccount {}

    @Test
    @DisplayName("M07 §3 · a subclass generated at run time is rejected when it is defined")
    void generatedSubclass_isRejected() throws IllegalAccessException {
        ClassDesc sealedAccount = ClassDesc.of(SealedAccount.class.getName());
        byte[] bytes = ClassFile.of()
                .build(
                        ClassDesc.of(SealedAccount.class.getPackageName() + ".GeneratedAccount"),
                        builder -> builder.withFlags(AccessFlag.PUBLIC, AccessFlag.FINAL)
                                .withSuperclass(sealedAccount));
        var lookup = MethodHandles.privateLookupIn(SealedAccount.class, MethodHandles.lookup());

        assertThatThrownBy(() -> lookup.defineClass(bytes))
                .isInstanceOf(IncompatibleClassChangeError.class)
                .hasMessageContaining("is not a permitted subclass of");
    }

    @Test
    @DisplayName("M07 §3 · Spring cannot build a class-based proxy for a sealed class, and the error hides why")
    void springClassProxy_failsForSealedClass() {
        var open = new ProxyFactory(new OpenAccount());
        open.setProxyTargetClass(true);
        var sealed = new ProxyFactory(new SealedAccount());
        sealed.setProxyTargetClass(true);

        assertThat(((OpenAccount) open.getProxy()).tier()).isEqualTo("standard");
        assertThatThrownBy(sealed::getProxy)
                .isInstanceOf(AopConfigException.class)
                .hasMessageStartingWith("Could not generate CGLIB subclass of class " + SealedAccount.class.getName())
                .hasRootCauseInstanceOf(InaccessibleObjectException.class)
                .satisfies(t -> assertThat(causes(t)).noneMatch(IncompatibleClassChangeError.class::isInstance));
    }

    private static List<Throwable> causes(Throwable t) {
        return Stream.iterate(t, Objects::nonNull, Throwable::getCause).toList();
    }
}
