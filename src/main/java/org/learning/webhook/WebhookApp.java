package org.learning.webhook;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.learning.webhook.config.ENV;
import org.learning.webhook.db.DataSources;
import org.learning.webhook.db.DbDemo;
import org.learning.webhook.db.DeliveryRepository;
import org.learning.webhook.db.JdbcDeliveryRepository;
import org.learning.webhook.delivery.DeliveryWorker;
import org.learning.webhook.delivery.FakeWebhookSender;
import org.learning.webhook.delivery.WebhookSender;
import org.learning.webhook.retry.ExponentialBackoff;
import org.learning.webhook.retry.RetryPolicy;

import java.time.Instant;
import java.util.function.LongSupplier;


public class WebhookApp {

    private static final int RUNS = 5;
    private static final long PAUSE_MS = 2_000;

    private WebhookApp(){}

    public static void main(String[] args){
        String url = ENV.required("DB_URL");
        String user = ENV.required("DB_USER");
        String password = ENV.required("DB_PASSWORD");

        try (HikariDataSource dataSource = DataSources.createPool(url, user, password)) {
            DeliveryRepository repository = new JdbcDeliveryRepository(dataSource::getConnection);
            WebhookSender sender = new FakeWebhookSender(d -> d.endpointId() == 2 ? 503 : 200);
            RetryPolicy policy = new ExponentialBackoff(60);
            LongSupplier clock = () -> Instant.now().getEpochSecond();

            DeliveryWorker worker = new DeliveryWorker("worker-A", repository, sender, policy, clock, 10, 30);

            for (int run = 1; run <= RUNS; run++) {
                int processed = worker.runOnce();
                System.out.println("run " + run + ": processed " + processed);
                if (run < RUNS) {
                    pause();
                }
            }
        }   // pool closes here
    }

    private static void pause() {
        try {
            Thread.sleep(PAUSE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting between runs", e);
        }
    }
}
