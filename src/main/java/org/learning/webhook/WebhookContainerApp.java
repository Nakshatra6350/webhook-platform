package org.learning.webhook;

import com.zaxxer.hikari.HikariDataSource;
import org.learning.webhook.config.Env;
import org.learning.webhook.container.MiniContainer;
import org.learning.webhook.db.DataSources;
import org.learning.webhook.db.DeliveryRepository;
import org.learning.webhook.db.JdbcDeliveryRepository;
import org.learning.webhook.delivery.DeliveryWorker;
import org.learning.webhook.delivery.FakeWebhookSender;
import org.learning.webhook.delivery.WebhookSender;
import org.learning.webhook.retry.ExponentialBackoff;
import org.learning.webhook.retry.RetryPolicy;

import java.time.Instant;
import java.util.function.LongSupplier;

/** Same app as WebhookApp, but the MiniContainer does the wiring and the shutdown. */
public final class WebhookContainerApp {

    private static final int RUNS = 5;
    private static final long PAUSE_MS = 2_000;

    private WebhookContainerApp() { }

    public static void main(String[] args) {
        String url = Env.required("DB_URL");
        String user = Env.required("DB_USER");
        String password = Env.required("DB_PASSWORD");

        try (MiniContainer container = new MiniContainer()) {
            registerBeans(container, url, user, password);

            DeliveryWorker worker = container.get(DeliveryWorker.class);
            for (int run = 1; run <= RUNS; run++) {
                int processed = worker.runOnce();
                System.out.println("run " + run + ": processed " + processed);
                if (run < RUNS) {
                    pause();
                }
            }
        }   // the container closes the pool (and any other AutoCloseable bean) here
    }

    /** The recipe book. Registered in "wrong" order on purpose: the container works out the build order. */
    private static void registerBeans(MiniContainer c, String url, String user, String password) {
        c.register(DeliveryWorker.class, x -> new DeliveryWorker("worker-A",
                x.get(DeliveryRepository.class), x.get(WebhookSender.class),
                x.get(RetryPolicy.class), x.get(LongSupplier.class), 10, 30));

        c.register(DeliveryRepository.class,
                x -> new JdbcDeliveryRepository(x.get(HikariDataSource.class)::getConnection));

        c.register(WebhookSender.class,
                x -> new FakeWebhookSender(d -> d.endpointId() == 2 ? 503 : 200));

        c.register(RetryPolicy.class, x -> new ExponentialBackoff(60));

        c.register(LongSupplier.class, x -> () -> Instant.now().getEpochSecond());

        c.register(HikariDataSource.class, x -> DataSources.createPool(url, user, password));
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