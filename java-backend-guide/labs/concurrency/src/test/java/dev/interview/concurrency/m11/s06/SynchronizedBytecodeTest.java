package dev.interview.concurrency.m11.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.support.InMemoryCompiler;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.spi.ToolProvider;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SynchronizedBytecodeTest {

    @Test
    @DisplayName("M11 §6 · synchronized on an int does not compile")
    void synchronizedOnAnInt_doesNotCompile() {
        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(Map.of("Tally", """
                class Tally {
                    private int count;

                    void increment() {
                        synchronized (count) {
                            count++;
                        }
                    }
                }
                """));

        assertThat(compiled.success()).isFalse();
        assertThat(compiled.errorCodes()).containsExactly("compiler.err.type.found.req");
        Diagnostic<?> error = compiled.diagnostics().getFirst();
        assertThat(error.getMessage(Locale.ROOT))
                .isEqualToIgnoringNewLines("unexpected type  required: reference  found:    int");
    }

    @Test
    @DisplayName("M11 §6 · javap shows monitorenter and monitorexit for a block and ACC_SYNCHRONIZED for a method")
    void javap_showsHowEachFormIsCompiled() throws Exception {
        String block = method(javap(PriceBook.class), "public void put(java.lang.String, long);");
        String method = method(javap(Account.class), "public synchronized void deposit(long);");

        // The block: one monitorenter, a monitorexit on the normal path and one in a handler for any exception.
        assertThat(block).containsOnlyOnce("monitorenter");
        assertThat(block.split("monitorexit", -1)).hasSize(3);
        assertThat(block).containsPattern("Exception table:\\s+from\\s+to\\s+target\\s+type(\\s+\\d+){3}\\s+any");
        assertThat(block).doesNotContain("ACC_SYNCHRONIZED");

        // The method: a flag the invocation instructions check, and no monitor instructions in the body.
        assertThat(method).contains("flags: (0x0021) ACC_PUBLIC, ACC_SYNCHRONIZED");
        assertThat(method).doesNotContain("monitorenter").doesNotContain("monitorexit");
    }

    private static String method(String javapOutput, String signature) {
        int start = javapOutput.indexOf(signature);
        assertThat(start).as("javap lists %s", signature).isNotNegative();
        int end = javapOutput.indexOf("\n\n", start);
        return javapOutput.substring(start, end < 0 ? javapOutput.length() : end);
    }

    private static String javap(Class<?> type) throws Exception {
        String classes = Path.of(
                        type.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toString();
        ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow();
        StringWriter out = new StringWriter();
        int exit =
                javap.run(new PrintWriter(out), new PrintWriter(out), "-c", "-v", "-p", "-cp", classes, type.getName());
        assertThat(exit).as(out.toString()).isZero();
        return out.toString();
    }
}
