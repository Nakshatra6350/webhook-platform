
package org.learning.webhook.delivery;

import org.junit.jupiter.api.Test;
import org.learning.webhook.schedule.RetryScheduler;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeliveryLoopTest {
    @Test
    void shouldProcessAllDueDeliveriesWithLatch() throws InterruptedException {

        // Create scheduler
        RetryScheduler scheduler = new RetryScheduler(10);
        DeliveryStats stats = new DeliveryStats();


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
                Runnable::run,
                stats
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
        DeliveryStats stats = new DeliveryStats();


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
                Runnable::run,
                stats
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
        DeliveryStats stats = new DeliveryStats();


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
                executor,
                stats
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

    @Test
    void shouldCountSuccessesAndFailuresExactlyUnderConcurrency() throws InterruptedException {
        int deliveries = 200;
        int endpoints = 4;
        String failingEndpoint = "endpoint-3";

        // 1. Schedule 200 deliveries, all already due, spread across 4 endpoints.
        RetryScheduler scheduler = new RetryScheduler(deliveries);
        for (int i = 0; i < deliveries; i++) {
            scheduler.schedule(new ScheduledDelivery(
                    "event-" + i, "endpoint-" + (i % endpoints), 1, 100));
        }

        DeliveryStats stats = new DeliveryStats();
        CountDownLatch handled = new CountDownLatch(deliveries);

        // 2. A pool of 8 threads, with a queue big enough that nothing is rejected.
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                8, 8, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(deliveries),
                new ThreadPoolExecutor.CallerRunsPolicy());

        // 3. The handler fails for one endpoint, and ALWAYS counts down (finally).
        DeliveryLoop loop = new DeliveryLoop(
                scheduler,
                delivery -> {
                    try {
                        if (delivery.endpointId().equals(failingEndpoint)) {
                            throw new RuntimeException("Endpoint down");
                        }
                    } finally {
                        handled.countDown();
                    }
                },
                () -> 1000L,
                pool,
                stats);

        Thread loopThread = new Thread(loop);
        loopThread.start();

        // 4. Wait until every delivery has reached the handler...
        try {
            assertTrue(handled.await(5, TimeUnit.SECONDS), "Not every delivery was handled in time");
        } finally {
            loop.stop();
            loopThread.join();
            pool.shutdown();
        }

        // 5. ...then wait until every task has FULLY finished, including the stats recording.
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "The pool didn't finish in time");

        // 6. Only now are the counts complete.
        assertEquals(150, stats.getSuccessCount());
        assertEquals(50, stats.getFailedCount());
        assertEquals(50, stats.getFailuresForEndpoint(failingEndpoint));
        assertEquals(0, stats.getFailuresForEndpoint("endpoint-0"));
    }
}
