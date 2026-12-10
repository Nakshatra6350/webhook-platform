package org.learning.webhook.config;

import com.zaxxer.hikari.HikariDataSource;
import org.learning.webhook.db.ConnectionSource;
import org.learning.webhook.db.DataSources;
import org.learning.webhook.db.DeliveryRepository;
import org.learning.webhook.db.JdbcDeliveryRepository;
import org.learning.webhook.delivery.DeliveryWorker;
import org.learning.webhook.delivery.FakeWebhookSender;
import org.learning.webhook.delivery.WebhookSender;
import org.learning.webhook.retry.ExponentialBackoff;
import org.learning.webhook.retry.RetryPolicy;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

import java.time.Instant;
import java.util.function.LongSupplier;

@Configuration @ComponentScan("org.learning.webhook")
public class WebhookConfig {

    @Bean
    HikariDataSource dataSource(Environment env) {
        return DataSources.createPool(
                env.getRequiredProperty("DB_URL"),
                env.getRequiredProperty("DB_USER"),
                env.getRequiredProperty("DB_PASSWORD"));
    }

    @Bean
    ConnectionSource connectionSource(HikariDataSource dataSource){
        return dataSource::getConnection;
    }

    @Bean
    WebhookSender webhookSender() {
        System.out.println("sender bean");
        return new FakeWebhookSender(d -> d.endpointId() == 2 ? 503 : 200);
    }


    @Bean
    RetryPolicy retryPolicy() {
        return new ExponentialBackoff(60);
    }

    @Bean
    LongSupplier clock() {
        return () -> Instant.now().getEpochSecond();
    }
}