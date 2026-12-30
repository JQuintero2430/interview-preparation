package dev.interview.concurrency.m13.s10;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

// Boot auto-configures an executor but does not turn @Async on: this annotation does.
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class AsyncConfig {}
