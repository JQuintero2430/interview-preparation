package dev.interview.concurrency.m13.outputs;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// Q13.25, after: a named executor for the mail calls only, bounded in threads and in queue. Core = max, because with
// a bounded queue the pool would otherwise grow only after the queue is full (M13 §3).
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class Q13_25MailConfig {

    public static final String EXECUTOR = "invoiceMailExecutor";

    @Bean(EXECUTOR)
    ThreadPoolTaskExecutor invoiceMailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(3);
        executor.setThreadNamePrefix("invoice-mail-");
        return executor;
    }
}
