package dev.interview.concurrency.m13.s10;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// Two named executors, neither called "taskExecutor": Boot backs off because an Executor bean exists.
@Configuration(proxyBeanMethods = false)
public class TwoExecutors {

    @Bean
    ThreadPoolTaskExecutor reportExecutor() {
        return pool("report-");
    }

    @Bean
    ThreadPoolTaskExecutor mailExecutor() {
        return pool("mail-");
    }

    private static ThreadPoolTaskExecutor pool(String prefix) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix(prefix);
        return executor;
    }
}
