package org.learning.webhook;

import org.learning.webhook.config.WebhookConfig;
import org.learning.webhook.delivery.DeliveryWorker;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.Arrays;

/** Same app as WebhookApp, but Spring's ApplicationContext does the wiring and the shutdown. */
public final class WebhookSpringApp {

    private static final int RUNS = 5;
    private static final long PAUSE_MS = 2_000;

    private WebhookSpringApp() { }

    public static void main(String[] args) {

        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(WebhookConfig.class)) {
            System.out.println("======= Context Ready =======");
            DeliveryWorker worker = context.getBean(DeliveryWorker.class);
            System.out.println(Arrays.toString(context.getBeanDefinitionNames()));
            for (int run = 1; run <= RUNS; run++) {
                int processed = worker.runOnce();
                System.out.println("run " + run + ": processed " + processed);
                if (run < RUNS) {
                    pause();
                }
            }
        }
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