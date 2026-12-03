package dev.interview.jvm.m08.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.support.InitLog;
import dev.interview.jvm.support.InMemoryCompiler;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The initialization procedure (JLS §12.4.2): one initializer run per class and loader, other threads wait for it,
// and a recursive request from the initializing thread returns at once, exposing prepared default values.
class InitializationProcedureTest {

    private static final Duration WAIT = Duration.ofSeconds(10);

    private static final String CYCLE = """
            public class Account {
                public static final int FEE = Defaults.fee(); // runs before BASE is assigned
                public static final int BASE = Integer.parseInt("100");
            }

            class Defaults {
                static int fee() {
                    return Account.BASE; // Account is being initialized by this thread: no wait, BASE is still 0
                }
            }
            """;
    private static final String SLOW = """
            import dev.interview.jvm.m08.support.InitLog;

            public class ExchangeRates {
                static {
                    InitLog.record("start");
                    InitLog.awaitGate(); // stands in for a slow remote call
                    InitLog.record("end");
                }

                public static double rate() {
                    return 1.1;
                }
            }
            """;

    @BeforeEach
    void resetLog() {
        InitLog.reset();
    }

    @Test
    @DisplayName("M08 §4 · a recursive initialization in the same thread sees a static field's default value")
    void recursiveInitialization_seesThePreparedDefaultValue() throws Exception {
        var result = InMemoryCompiler.compile(Map.of("Account", CYCLE));
        assertThat(result.success()).as("%s", result.diagnostics()).isTrue();

        Class<?> account = Class.forName("Account", true, result.load("Account").getClassLoader());

        assertThat(account.getField("FEE").getInt(null)).isZero();
        assertThat(account.getField("BASE").getInt(null)).isEqualTo(100);
    }

    @Test
    @DisplayName("M08 §4 · a second thread waits while another thread runs the initializer, which runs once")
    void secondThread_waitsForTheInitializerThatIsRunning() throws Exception {
        var result = InMemoryCompiler.compile(Map.of("ExchangeRates", SLOW), InitLog.compilerOptions());
        assertThat(result.success()).as("%s", result.diagnostics()).isTrue();
        Class<?> rates = result.load("ExchangeRates");

        Thread first = Thread.ofPlatform().start(() -> initialize(rates));
        InitLog.awaitEvent("start");
        Thread second = Thread.ofPlatform().start(() -> initialize(rates));
        boolean secondFinished = second.join(Duration.ofMillis(500));

        assertThat(secondFinished).isFalse();
        assertThat(InitLog.events()).containsExactly("start");
        assertThat(second.getState()).isEqualTo(Thread.State.RUNNABLE); // HotSpot: not WAITING, not BLOCKED

        InitLog.openGate();
        assertThat(first.join(WAIT)).isTrue();
        assertThat(second.join(WAIT)).isTrue();
        assertThat(InitLog.events()).containsExactly("start", "end");
    }

    private static void initialize(Class<?> type) {
        try {
            Class.forName(type.getName(), true, type.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
