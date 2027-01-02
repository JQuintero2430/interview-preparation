package dev.interview.concurrency.m13.ex4;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

// The Spring side of Ex13.4: @Async turned on, one bounded and named executor for report work, the context
// decorator, the rejection counter, the uncaught-exception handler, and a two-phase shutdown bounded in time.
@Configuration(proxyBeanMethods = false)
@EnableAsync
@EnableConfigurationProperties(ReportsExecutorSettings.class)
public class ReportsAsyncConfiguration {

    public static final String REPORTS_EXECUTOR = "reportsExecutor";

    @Bean(REPORTS_EXECUTOR)
    GracefulTaskExecutor reportsExecutor(ReportsExecutorSettings settings, CountingRejectionHandler rejections) {
        GracefulTaskExecutor executor = new GracefulTaskExecutor();
        executor.setThreadNamePrefix("reports-");
        executor.setCorePoolSize(settings.coreSize());
        executor.setMaxPoolSize(settings.maxSize());
        executor.setQueueCapacity(settings.queueCapacity());
        executor.setRejectedExecutionHandler(rejections);
        executor.setTaskDecorator(new RequestContextTaskDecorator());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationMillis(settings.awaitTermination().toMillis());
        return executor;
    }

    @Bean
    CountingRejectionHandler reportRejections() {
        return new CountingRejectionHandler();
    }

    @Bean
    ReportFailures reportFailures() {
        return new ReportFailures();
    }

    @Bean
    AsyncConfigurer reportFailureHandler(ReportFailures failures) {
        return new ReportFailureHandler(failures);
    }

    @Bean
    ReportService reportService(ReportSource source) {
        return new ReportService(source);
    }

    // reports is the @Async proxy, so reports::render goes through it.
    @Bean
    ReportDesk reportDesk(ReportService reports, ReportsExecutorSettings settings) {
        return new ReportDesk(reports::render, settings.retryAfter());
    }
}
