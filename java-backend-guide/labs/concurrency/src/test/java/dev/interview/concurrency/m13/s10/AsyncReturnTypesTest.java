package dev.interview.concurrency.m13.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AsyncReturnTypesTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(AsyncConfig.class)
            .withBean(ThreadLog.class)
            .withBean(AsyncReports.class);

    @Test
    @DisplayName(
            "M13 §10 · a CompletableFuture-returning @Async method gives the caller the value of the method's future")
    void completableFutureCarriesTheValue() {
        boot.run(context -> {
            CompletableFuture<String> page = context.getBean(AsyncReports.class).render("daily");

            assertThat(page.get(5, TimeUnit.SECONDS)).startsWith("daily rendered on task-");
        });
    }

    @Test
    @DisplayName(
            "M13 §10 · a CompletableFuture-returning @Async method completes exceptionally with the thrown exception")
    void completableFutureCarriesTheFailure() {
        boot.run(context -> {
            CompletableFuture<String> page = context.getBean(AsyncReports.class).renderBroken("daily");

            assertThatThrownBy(() -> page.orTimeout(5, TimeUnit.SECONDS).join())
                    .isInstanceOf(CompletionException.class)
                    .cause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("template missing for daily");
        });
    }

    @Test
    @DisplayName("M13 §10 · an @Async method returning String is refused at the call and its body never runs")
    void otherReturnTypesAreRefused() {
        boot.run(context -> {
            AsyncReports reports = context.getBean(AsyncReports.class);

            assertThatThrownBy(() -> reports.title("daily"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid return type for async method (only Future and void supported): "
                            + "class java.lang.String");
            reports.refresh("after");
            context.getBean(ThreadLog.class).awaitFirst(BOUND);
            assertThat(reports.titleCalls()).isZero();
        });
    }
}
