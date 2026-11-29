package dev.interview.javalanguage.m07.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.lang.reflect.InaccessibleObjectException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The section's code example: src/test/resources/m07/s07/shop, four modules compiled and loaded per test.
class ShopModulesTest {

    private static final String BILLING_INFO = "shop.billing/module-info.java";

    @TempDir
    Path dir;

    private ModuleWorkspace shop() {
        return new ModuleWorkspace(dir).copyResources("m07/s07/shop");
    }

    private static ModuleLayer load(ModuleWorkspace workspace, ModuleWorkspace.Compilation compilation) {
        assertThat(compilation.success()).as(compilation.messages()).isTrue();
        return workspace.layer(List.of(compilation.output()), "shop.app");
    }

    @Test
    @DisplayName(
            "M07 §7 · the shop modules compile and run: transitive Money, exported API, mapper reads the opened model")
    void shopRuns() throws Throwable {
        var workspace = shop();
        ModuleLayer layer = load(workspace, workspace.compileAll("out"));

        assertThat(ModuleWorkspace.call(layer, "shop.app", "shop.app.Main", "run"))
                .isEqualTo("Money[cents=11900, currency=EUR] {number=INV-7, total=Money[cents=11900, currency=EUR]}");
        assertThat(layer.modules())
                .extracting(Module::getName)
                .containsExactlyInAnyOrder("shop.app", "shop.billing", "shop.mapper", "shop.money");
    }

    @Test
    @DisplayName("M07 §7 · without the opens line the mapper fails with InaccessibleObjectException")
    void withoutOpens_mapperFails() {
        var workspace = shop();
        workspace.write(BILLING_INFO, read(workspace).replace("opens shop.billing.model to shop.mapper;", ""));
        ModuleLayer layer = load(workspace, workspace.compileAll("out"));

        assertThatThrownBy(() -> ModuleWorkspace.call(layer, "shop.app", "shop.app.Main", "run"))
                .isInstanceOf(InaccessibleObjectException.class)
                .hasMessageContaining(
                        "module shop.billing does not \"opens shop.billing.model\" to module shop.mapper");
    }

    @Test
    @DisplayName("M07 §7 · a qualified opens lets only the named module reflect on the package")
    void qualifiedOpens_onlyForMapper() throws Exception {
        var workspace = shop();
        ModuleLayer layer = load(workspace, workspace.compileAll("out"));
        Module billing = layer.findModule("shop.billing").orElseThrow();
        Class<?> invoice = layer.findLoader("shop.billing").loadClass("shop.billing.model.Invoice");

        assertThat(billing.isOpen(
                        "shop.billing.model", layer.findModule("shop.mapper").orElseThrow()))
                .isTrue();
        assertThat(billing.isOpen("shop.billing.model", ShopModulesTest.class.getModule()))
                .isFalse();
        assertThatThrownBy(() -> invoice.getDeclaredField("number").setAccessible(true))
                .isInstanceOf(InaccessibleObjectException.class);
    }

    @Test
    @DisplayName("M07 §7 · shop.app cannot compile against the encapsulated shop.billing.internal")
    void internalPackage_isNotVisible() {
        var compilation = shop().write(
                        "shop.app/shop/app/Peek.java",
                        "package shop.app; class Peek { Object t = shop.billing.internal.TaxTable.class; }")
                .compileAll("out");

        assertThat(compilation.errorCodes()).containsExactly("compiler.err.package.not.visible");
    }

    @Test
    @DisplayName("M07 §7 · without requires transitive, shop.app would have to require shop.money itself")
    void withoutTransitive_appCannotSeeMoney() {
        var workspace = shop();
        workspace.write(
                BILLING_INFO, read(workspace).replace("requires transitive shop.money;", "requires shop.money;"));

        var compilation = workspace.compileAll("out");

        assertThat(compilation.errorCodes()).containsOnly("compiler.err.package.not.visible");
    }

    private static String read(ModuleWorkspace workspace) {
        try {
            return java.nio.file.Files.readString(workspace.sourceRoot().resolve(BILLING_INFO));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
