
package org.learning.webhook.delivery;

import org.learning.webhook.model.DeliveryOutcome;
import org.learning.webhook.model.StatusClassifier;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.ToIntFunction;

public final class DeliveryAttempt {

    private DeliveryAttempt() {
        // Utility class; prevent instantiation.
    }

    public static CompletableFuture<DeliveryOutcome> run(
            ScheduledDelivery delivery,
            ToIntFunction<ScheduledDelivery> sender,
            Executor executor,
            long timeoutMillis) {

        Objects.requireNonNull(delivery, "delivery");
        Objects.requireNonNull(sender, "sender");
        Objects.requireNonNull(executor, "executor");

        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException(
                    "timeoutMillis must be positive, got: " + timeoutMillis
            );
        }

        return CompletableFuture
                .supplyAsync(() -> sender.applyAsInt(delivery), executor)
                .orTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .handle((status, exception) -> {
                    if (exception != null) {
                        System.err.println(
                                "Delivery attempt failed for event "
                                        + delivery.eventId() + ": " + exception
                        );

                        return DeliveryOutcome.RETRY;
                    }

                    // Classification errors deliberately remain visible.
                    return StatusClassifier.decide(status);
                });
    }
}
