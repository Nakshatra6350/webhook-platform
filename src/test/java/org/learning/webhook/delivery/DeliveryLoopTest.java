
package org.learning.webhook.delivery;

import org.junit.jupiter.api.Test;
import org.learning.webhook.schedule.RetryScheduler;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeliveryLoopTest {
    @Test
    void shouldProcessAllDueDeliveriesWithLatch() throws InterruptedException {

        // Create scheduler
        RetryScheduler scheduler = new RetryScheduler(10);

        // Create three deliveries that are already due
        ScheduledDelivery d1 =
                new ScheduledDelivery("event-A", "endpoint-1", 1, 100);

        ScheduledDelivery d2 =
                new ScheduledDelivery("event-B", "endpoint-1", 1, 200);

        ScheduledDelivery d3 =
                new ScheduledDelivery("event-C", "endpoint-1", 1, 300);

        scheduler.schedule(d1);
        scheduler.schedule(d2);
        scheduler.schedule(d3);

        // Collect processed deliveries
        List<ScheduledDelivery> processed = new ArrayList<>();

        CountDownLatch done = new CountDownLatch(scheduler.size());

        // Create delivery loop
        DeliveryLoop deliveryLoop = new DeliveryLoop(
                scheduler,
                delivery -> {
                    processed.add(delivery);
                    done.countDown();
                },
                () -> 1000L,
                Runnable::run
        );



        // Start worker thread
        Thread workerThread = new Thread(deliveryLoop);

        workerThread.start();

        assertTrue(done.await(5, TimeUnit.SECONDS));

        // Give the loop time to process deliveries

        // Stop worker and wait for termination
        deliveryLoop.stop();
        workerThread.join();

        // Verify results
        assertEquals(3, processed.size());
        assertEquals(List.of(d1, d2, d3), processed);
    }

    @Test
    void shouldContinueProcessingWhenOneDeliveryFailsWithLatch() throws InterruptedException {

        RetryScheduler scheduler = new RetryScheduler(10);

        ScheduledDelivery d1 =
                new ScheduledDelivery("event-A", "endpoint-1", 1, 100);

        ScheduledDelivery d2 =
                new ScheduledDelivery("event-B", "endpoint-1", 1, 200);

        ScheduledDelivery d3 =
                new ScheduledDelivery("event-C", "endpoint-1", 1, 300);

        scheduler.schedule(d1);
        scheduler.schedule(d2);
        scheduler.schedule(d3);

        List<ScheduledDelivery> processed = new ArrayList<>();

        CountDownLatch done = new CountDownLatch(2);

        DeliveryLoop deliveryLoop = new DeliveryLoop(
                scheduler,
                delivery -> {
                    if (delivery.eventId().equals("event-B")) {
                        throw new RuntimeException("Simulated delivery failure");
                    }

                    processed.add(delivery);
                    done.countDown();
                },
                () -> 1000L,
                Runnable::run
        );

        Thread workerThread = new Thread(deliveryLoop);

        workerThread.start();

        assertTrue(done.await(5, TimeUnit.SECONDS));

        deliveryLoop.stop();
        workerThread.join();

        // event-A and event-C should still be processed.
        assertEquals(2, processed.size());
        assertEquals(List.of(d1, d3), processed);
    }

    @Test
    void shouldProcessFastDeliveriesWithoutWaitingForSlowDelivery()
            throws InterruptedException {

        RetryScheduler scheduler = new RetryScheduler(10);

        ScheduledDelivery slow =
                new ScheduledDelivery("event-A", "endpoint-1", 1, 100);

        ScheduledDelivery fast1 =
                new ScheduledDelivery("event-B", "endpoint-1", 1, 200);

        ScheduledDelivery fast2 =
                new ScheduledDelivery("event-C", "endpoint-1", 1, 300);

        scheduler.schedule(slow);
        scheduler.schedule(fast1);
        scheduler.schedule(fast2);

        List<ScheduledDelivery> processed = Collections.synchronizedList(new ArrayList<>());

        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch fastCompleted = new CountDownLatch(2);

        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                4,
                4,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(10),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );

        DeliveryLoop deliveryLoop = new DeliveryLoop(
                scheduler,
                delivery -> {
                    if (delivery.eventId().equals("event-A")) {

                        slowStarted.countDown();

                        try {
                            Thread.sleep(500);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }

                    processed.add(delivery);

                    if (!delivery.eventId().equals("event-A")) {
                        fastCompleted.countDown();
                    }
                },
                () -> 1000L,
                executor
        );

        Thread workerThread = new Thread(deliveryLoop);

        try {
            workerThread.start();

            // Ensure the slow handler has actually started.
            assertTrue(slowStarted.await(2, TimeUnit.SECONDS));

            // Both fast deliveries must finish within 200 ms.
            assertTrue(
                    fastCompleted.await(200, TimeUnit.MILLISECONDS),
                    "Fast deliveries should not wait for the slow delivery"
            );

        } finally {
            deliveryLoop.stop();
            workerThread.join();

            executor.shutdown();

            if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(2, TimeUnit.SECONDS);
            }
        }

        assertEquals(3, processed.size());
        assertTrue(processed.contains(slow));
        assertTrue(processed.contains(fast1));
        assertTrue(processed.contains(fast2));
    }
}
