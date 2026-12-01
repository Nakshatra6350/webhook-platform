
package org.learning.webhook.delivery;

import org.junit.jupiter.api.Test;
import org.learning.webhook.schedule.RetryScheduler;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeliveryLoopTest {

    @Test
    void shouldProcessAllDueDeliveries() throws InterruptedException {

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

        // Create delivery loop
        DeliveryLoop deliveryLoop = new DeliveryLoop(
                scheduler,
                processed::add,
                () -> 1000L
        );

        // Start worker thread
        Thread workerThread = new Thread(deliveryLoop);

        workerThread.start();

        // Give the loop time to process deliveries
        Thread.sleep(200);

        // Stop worker and wait for termination
        deliveryLoop.stop();
        workerThread.join();

        // Verify results
        assertEquals(3, processed.size());
        assertEquals(List.of(d1, d2, d3), processed);
    }

    @Test
    void shouldContinueProcessingWhenOneDeliveryFails() throws InterruptedException {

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

        DeliveryLoop deliveryLoop = new DeliveryLoop(
                scheduler,
                delivery -> {
                    if (delivery.eventId().equals("event-B")) {
                        throw new RuntimeException("Simulated delivery failure");
                    }

                    processed.add(delivery);
                },
                () -> 1000L
        );

        Thread workerThread = new Thread(deliveryLoop);

        workerThread.start();

        Thread.sleep(200);

        deliveryLoop.stop();
        workerThread.join();

        // event-A and event-C should still be processed.
        assertEquals(List.of(d1, d3), processed);
    }
}
