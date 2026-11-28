package dev.interview.javalanguage.m07.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// Compile-time rules of sealed types (JLS 25 §8.1.1.2, §8.1.6, §9.1.1.4), asserted by javac diagnostic keys.
class SealedRulesTest {

    private static InMemoryCompiler.Result compile(String source) {
        return InMemoryCompiler.compile(Map.of("Shape", source), "--release", "25");
    }

    static Stream<Arguments> rejectedHierarchies() {
        return Stream.of(
                Arguments.of(
                        "permits without sealed",
                        "interface Shape permits Circle {} final class Circle implements Shape {}",
                        "compiler.err.invalid.permits.clause"),
                Arguments.of(
                        "a permits entry that does not extend the sealed type",
                        "sealed class Shape permits Circle {} final class Circle {}",
                        "compiler.err.invalid.permits.clause"),
                Arguments.of(
                        "a class listed twice in permits",
                        "sealed interface Shape permits Circle, Circle {} record Circle() implements Shape {}",
                        "compiler.err.invalid.permits.clause"),
                Arguments.of(
                        "a sealed type without permits and without subclasses in its file",
                        "sealed interface Shape {}",
                        "compiler.err.sealed.class.must.have.subclasses"),
                Arguments.of(
                        "non-sealed without a sealed supertype",
                        "non-sealed class Shape {}",
                        "compiler.err.non.sealed.with.no.sealed.supertype"),
                Arguments.of(
                        "non-sealed on a subclass of a non-sealed class",
                        "sealed interface Shape permits Blob {} non-sealed class Blob implements Shape {}"
                                + " non-sealed class Splat extends Blob {}",
                        "compiler.err.non.sealed.with.no.sealed.supertype"),
                Arguments.of(
                        "final and sealed together",
                        "sealed class Shape permits Circle {} final sealed class Circle extends Shape {}",
                        "compiler.err.illegal.combination.of.modifiers"),
                Arguments.of(
                        "a local class",
                        "sealed interface Shape {} final class Circle implements Shape {}"
                                + " class Use { void m() { final class Local implements Shape {} } }",
                        "compiler.err.local.classes.cant.extend.sealed"),
                Arguments.of(
                        "an anonymous class",
                        "sealed interface Shape permits Circle {} final class Circle implements Shape {}"
                                + " class Use { Shape s = new Shape() {}; }",
                        "compiler.err.local.classes.cant.extend.sealed"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedHierarchies")
    @DisplayName("M07 §3 · sealed hierarchies javac rejects, with their keys")
    void rejectedHierarchies_reportTheirKeys(String label, String source, String key) {
        assertThat(compile(source).errorCodes()).as(label).containsExactly(key);
    }

    @Test
    @DisplayName("M07 §3 · a permitted subclass without final, sealed or non-sealed does not compile")
    void permittedSubclass_needsAModifier() {
        var noModifier = compile("sealed interface Shape permits Circle {} class Circle implements Shape {}");
        var finalCircle = compile("sealed interface Shape permits Circle {} final class Circle implements Shape {}");
        var sealedCircle = compile("sealed interface Shape permits Circle {}"
                + " sealed class Circle implements Shape permits Dot {} final class Dot extends Circle {}");
        var nonSealedCircle =
                compile("sealed interface Shape permits Circle {} non-sealed class Circle implements Shape {}");

        assertThat(noModifier.errorCodes()).containsExactly("compiler.err.non.sealed.sealed.or.final.expected");
        assertThat(Stream.of(finalCircle, sealedCircle, nonSealedCircle))
                .allSatisfy(result -> assertThat(result.success()).isTrue());
    }

    @Test
    @DisplayName("M07 §3 · a class not listed in permits cannot extend a sealed class")
    void unlistedClass_cannotExtend() {
        var result = compile("sealed class Shape permits Circle {} final class Circle extends Shape {}"
                + " final class Square extends Shape {}");

        assertThat(result.errorCodes()).containsExactly("compiler.err.cant.inherit.from.sealed");
    }

    @Test
    @DisplayName("M07 §3 · a permitted subclass in another package of the unnamed module does not compile")
    void permittedSubclass_inAnotherPackage_ofTheUnnamedModule() {
        var otherPackage = InMemoryCompiler.compile(
                Map.of(
                        "a/Shape", "package a; public sealed interface Shape permits b.Circle {}",
                        "b/Circle", "package b; public final class Circle implements a.Shape {}"),
                "--release",
                "25");
        var samePackage = InMemoryCompiler.compile(
                Map.of(
                        "a/Shape", "package a; public sealed interface Shape permits a.Circle {}",
                        "a/Circle", "package a; public final class Circle implements a.Shape {}"),
                "--release",
                "25");

        assertThat(otherPackage.errorCodes())
                .containsExactly("compiler.err.class.in.unnamed.module.cant.extend.sealed.in.diff.package");
        assertThat(samePackage.success()).isTrue();
    }

    @Test
    @DisplayName("M07 §3 · without permits, the subclasses in the same file are the permitted ones")
    void permitsClause_canBeInferredFromTheFile() {
        var inferred = compile("sealed interface Shape {} record Circle() implements Shape {}"
                + " record Square() implements Shape {}");

        assertThat(inferred.success()).isTrue();
    }

    @Test
    @DisplayName("M07 §3 · records and enums implement a sealed interface without a modifier")
    void recordsAndEnums_areImplicitlyFinalOrSealed() {
        var result = compile("sealed interface Shape permits Unit, Circle {} enum Unit implements Shape { POINT }"
                + " record Circle(double r) implements Shape {}");

        assertThat(result.success()).isTrue();
    }

    @Test
    @DisplayName("M07 §3 · a non-sealed subclass is open to classes javac never saw")
    void nonSealedSubclass_isOpen() {
        var result = InMemoryCompiler.compile(
                Map.of(
                        "Shape", "sealed interface Shape permits Blob {} non-sealed class Blob implements Shape {}",
                        "Splat", "class Splat extends Blob {} class Drip extends Splat {}"),
                "--release",
                "25");

        assertThat(result.success()).isTrue();
    }

    @Test
    @DisplayName(
            "M07 §3 · a cast from a sealed class to an unrelated interface is rejected unless a branch is non-sealed")
    void narrowingConversion_followsTheSealedHierarchy() {
        var allFinal = compile(
                "interface Audited {} sealed class Shape permits Circle {} final class Circle extends Shape {}"
                        + " class Use { boolean t(Shape s) { return s instanceof Audited; } Audited c(Shape s) { return (Audited) s; } }");
        var oneNonSealed = compile("interface Audited {} sealed class Shape permits Circle, Blob {}"
                + " final class Circle extends Shape {} non-sealed class Blob extends Shape {}"
                + " class Use { boolean t(Shape s) { return s instanceof Audited; } }");

        assertThat(allFinal.errorCodes()).containsExactly("compiler.err.prob.found.req", "compiler.err.prob.found.req");
        assertThat(oneNonSealed.success()).isTrue();
    }

    @Test
    @DisplayName("M07 §3 · adding a record breaks the exhaustive switch at compile time but not the instanceof chain")
    void newSubtype_breaksTheSwitch_notTheChain() {
        String hierarchy =
                "sealed interface Shape permits Circle, Square, Triangle {} record Circle() implements Shape {}"
                        + " record Square() implements Shape {} record Triangle() implements Shape {}";
        var exhaustiveSwitch = compile(hierarchy
                + " class Use { int f(Shape s) { return switch (s) { case Circle c -> 1; case Square q -> 2; }; } }");
        var instanceofChain = compile(hierarchy + " class Use { int f(Shape s) {"
                + " if (s instanceof Circle) return 1; else if (s instanceof Square) return 2;"
                + " else throw new IllegalArgumentException(); } }");

        assertThat(exhaustiveSwitch.errorCodes()).containsExactly("compiler.err.not.exhaustive");
        assertThat(instanceofChain.success()).isTrue();
    }

    @Test
    @DisplayName("M07 §3 · only an abstract sealed class is covered by its permitted subclasses")
    void concreteSealedClass_isNotCoveredByItsSubclasses() {
        String use = " class Use { int f(Shape s) { return switch (s) { case Circle c -> 1; case Square q -> 2; }; } }";
        var abstractShape = compile("abstract sealed class Shape permits Circle, Square {}"
                + " final class Circle extends Shape {} final class Square extends Shape {}" + use);
        var concreteShape = compile("sealed class Shape permits Circle, Square {}"
                + " final class Circle extends Shape {} final class Square extends Shape {}" + use);

        assertThat(abstractShape.success()).isTrue();
        assertThat(concreteShape.errorCodes()).containsExactly("compiler.err.not.exhaustive");
    }
}
