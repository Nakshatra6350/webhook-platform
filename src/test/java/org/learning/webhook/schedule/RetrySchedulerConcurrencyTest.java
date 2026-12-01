
package org.learning.webhook.schedule;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RetrySchedulerConcurrencyTest {

    @Test
    void shouldMaintainCapacityWithConcurrentScheduling()
            throws InterruptedException {

        int capacity = 500;
        int threadCount = 10;
        int deliveriesPerThread = 100;

        RetryScheduler scheduler = new RetryScheduler(capacity);

        Thread[] threads = new Thread[threadCount];
        Throwable[] errors = new Throwable[threadCount];
        int[] accepted = new int[threadCount];

        // First loop: Create and start all threads.
        for (int i = 0; i < threadCount; i++) {

            int threadNumber = i;

            threads[i] = new Thread(() -> {

                try {
                    for (int j = 0; j < deliveriesPerThread; j++) {
                        ScheduledDelivery delivery = new ScheduledDelivery(
                                "event-" + threadNumber + "-" + j,
                                "endpoint-" + threadNumber,
                                1,
                                1000 + j);
                        if (scheduler.schedule(delivery)) {
                            accepted[threadNumber]++;
                        }
                    }
                } catch (Throwable t) {
                    errors[threadNumber] = t;    // the first failure stops this thread
                }
            });

            threads[i].start();
        }

        // Second loop: Wait for every thread to finish.
        for (Thread thread : threads) {
            thread.join();
        }

        for (Throwable error : errors) {
            assertNull(error, "A worker thread failed");
        }

        assertEquals(capacity, Arrays.stream(accepted).sum());

        // All threads have completed. Queue must not exceed capacity.
        assertEquals(capacity, scheduler.size());
    }
}
