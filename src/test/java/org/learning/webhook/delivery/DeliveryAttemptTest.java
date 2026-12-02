
package org.learning.webhook.delivery;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.learning.webhook.model.DeliveryOutcome;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryAttemptTest {

    private static final long TIMEOUT_MILLIS = 100;

    private final ScheduledDelivery delivery =
            new ScheduledDelivery("event-1", "endpoint-1", 1, 100);

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(4);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdown();

        if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
            executor.shutdownNow();
            executor.awaitTermination(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void shouldReturnSuccessForHttp200() {

        try {
            DeliveryOutcome outcome = DeliveryAttempt.run(
                    delivery,
                    d -> 200,
                    executor,
                    TIMEOUT_MILLIS
            ).join();

            assertEquals(DeliveryOutcome.SUCCESS, outcome);
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void shouldReturnGiveUpForHttp404() {

        try {
            DeliveryOutcome outcome = DeliveryAttempt.run(
                    delivery,
                    d -> 404,
                    executor,
                    TIMEOUT_MILLIS
            ).join();

            assertEquals(DeliveryOutcome.GIVE_UP, outcome);
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void shouldReturnRetryWhenSenderThrows() {

        try {
            DeliveryOutcome outcome = DeliveryAttempt.run(
                    delivery,
                    d -> {
                        throw new RuntimeException("Connection failed");
                    },
                    executor,
                    TIMEOUT_MILLIS
            ).join();

            assertEquals(DeliveryOutcome.RETRY, outcome);
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void shouldReturnRetryWhenSenderTimesOut() {

        try {
            DeliveryOutcome outcome = DeliveryAttempt.run(
                    delivery,
                    d -> {
                        try {
                            Thread.sleep(500);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        return 200;
                    },
                    executor,
                    TIMEOUT_MILLIS
            ).join();

            assertEquals(DeliveryOutcome.RETRY, outcome);
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void shouldExposeInvalidHttpStatus() {

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> DeliveryAttempt.run(delivery, d -> 700, executor, TIMEOUT_MILLIS).join());
        assertInstanceOf(IllegalArgumentException.class, thrown.getCause());
    }


    private void shutdown(ExecutorService executor) {
        executor.shutdown();

        try {
            if (!executor.awaitTermination(1, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
