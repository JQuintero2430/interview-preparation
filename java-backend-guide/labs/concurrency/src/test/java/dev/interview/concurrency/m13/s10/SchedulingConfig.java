package dev.interview.concurrency.m13.s10;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// Like @Async, @Scheduled does nothing until scheduling is enabled.
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {}
