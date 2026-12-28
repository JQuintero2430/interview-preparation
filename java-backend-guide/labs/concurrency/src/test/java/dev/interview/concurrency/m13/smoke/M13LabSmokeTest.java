package dev.interview.concurrency.m13.smoke;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// Proves the module 13 routes work in this lab (M13 plan §1). Section claims are asserted by the section tests.
class M13LabSmokeTest {

    @Test
    @DisplayName(
            "M13 smoke · Executors.newFixedThreadPool is a ThreadPoolExecutor with an unbounded queue and AbortPolicy")
    void fixedThreadPoolInternals() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            assertThat(pool).isInstanceOf(ThreadPoolExecutor.class);
            ThreadPoolExecutor executor = (ThreadPoolExecutor) pool;
            assertThat(executor.getCorePoolSize()).isEqualTo(2);
            assertThat(executor.getMaximumPoolSize()).isEqualTo(2);
            assertThat(executor.getQueue()).isInstanceOf(LinkedBlockingQueue.class);
            assertThat(executor.getQueue().remainingCapacity()).isEqualTo(Integer.MAX_VALUE);
            assertThat(executor.getRejectedExecutionHandler()).isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);
        } finally {
            pool.shutdown();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName(
            "M13 smoke · CompletableFuture's default executor is a ForkJoinPool and supplyAsync runs off the caller")
    void completableFutureDefaultExecutor() {
        Thread caller = Thread.currentThread();

        Thread runner = CompletableFuture.supplyAsync(Thread::currentThread)
                .orTimeout(5, TimeUnit.SECONDS)
                .join();

        assertThat(new CompletableFuture<Void>().defaultExecutor()).isInstanceOf(ForkJoinPool.class);
        assertThat(runner).isNotSameAs(caller);
    }

    @Test
    @DisplayName("M13 smoke · a child JVM with -XX:ActiveProcessorCount=4 sizes the common pool at 3")
    void commonPoolParallelismInAChildJvm() throws IOException, InterruptedException {
        ChildJvm.Result result = ChildJvm.run(CommonPoolProbe.class, Map.of(), List.of("-XX:ActiveProcessorCount=4"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).contains("parallelism=3");
    }

    @Test
    @DisplayName(
            "M13 smoke · Boot's task execution auto-configuration gives a ThreadPoolTaskExecutor: core 8, task- prefix")
    void bootApplicationTaskExecutor() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasBean("applicationTaskExecutor");
                    ThreadPoolTaskExecutor executor =
                            context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor.class);
                    assertThat(executor.getCorePoolSize()).isEqualTo(8);
                    assertThat(executor.getThreadNamePrefix()).isEqualTo("task-");
                });
    }
}
