package org.learning.webhook.config;

import com.zaxxer.hikari.HikariDataSource;
import org.learning.webhook.db.DataSources;
import org.learning.webhook.db.DeliveryRepository;
import org.learning.webhook.db.JdbcDeliveryRepository;
import org.learning.webhook.delivery.DeliveryWorker;
import org.learning.webhook.delivery.FakeWebhookSender;
import org.learning.webhook.delivery.WebhookSender;
import org.learning.webhook.retry.ExponentialBackoff;
import org.learning.webhook.retry.RetryPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;
import org.springframework.core.env.Environment;

import java.time.Instant;
import java.util.function.LongSupplier;

@Configuration
public class WebhookConfig {

    private static final String WORKER_ID = "worker-A";
    private static final int BATCH_SIZE = 10;
    private static final long LEASE_SECONDS = 30;

    @Bean
    HikariDataSource dataSource(Environment env) {
        System.out.println("creating datasource bean");
        return DataSources.createPool(
                env.getRequiredProperty("DB_URL"),
                env.getRequiredProperty("DB_USER"),
                env.getRequiredProperty("DB_PASSWORD"));
    }

    @Bean
    DeliveryRepository deliveryRepository(HikariDataSource dataSource) {
        System.out.println("creating delivery repository bean");
        return new JdbcDeliveryRepository(dataSource::getConnection);
    }

    @Bean
    WebhookSender webhookSender() {
        System.out.println("creating sender bean");
        return new FakeWebhookSender(d -> d.endpointId() == 2 ? 503 : 200);
    }

    @Bean
    RetryPolicy retryPolicy() {
        System.out.println("creating retry policy bean");
        return new ExponentialBackoff(60);
    }

    @Bean
    LongSupplier clock() {
        System.out.println("creating clock bean");
        return () -> Instant.now().getEpochSecond();
    }

    // Parameters = other beans only. Plain settings live inside the method.
    @Bean
    DeliveryWorker deliveryWorker(DeliveryRepository deliveryRepository,
                                  WebhookSender webhookSender,
                                  RetryPolicy retryPolicy,
                                  LongSupplier clock) {
        System.out.println("creating delivery worker bean");
        return new DeliveryWorker(WORKER_ID, deliveryRepository, webhookSender,
                retryPolicy, clock, BATCH_SIZE, LEASE_SECONDS);
    }
}