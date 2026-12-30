package io.store.payment.webhook;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import io.store.payment.payment.CompletionProperties;

@Configuration
@EnableScheduling
@EnableConfigurationProperties({WebhookProperties.class, CompletionProperties.class})
class WebhookConfig {

    /**
     * A small pool for webhook deliveries. A delivery may wait seconds between retries, so it must not run on the
     * thread of the job that completes payments. Daemon threads: they never keep the JVM from shutting down.
     */
    @Bean(destroyMethod = "shutdown")
    ExecutorService webhookExecutor() {
        AtomicInteger counter = new AtomicInteger();
        return Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "webhook-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }
}
