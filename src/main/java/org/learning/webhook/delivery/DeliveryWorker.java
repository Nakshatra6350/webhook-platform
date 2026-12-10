package org.learning.webhook.delivery;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.learning.webhook.db.ClaimedDelivery;
import org.learning.webhook.db.DeliveryRepository;
import org.learning.webhook.model.DeliveryOutcome;
import org.learning.webhook.model.StatusClassifier;
import org.learning.webhook.retry.RetryPolicy;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

@Component
public final class DeliveryWorker {

    private final String workerId;
    private final DeliveryRepository repository;
    private final WebhookSender sender;
    private final RetryPolicy retryPolicy;
    private final LongSupplier clock;
    private final int batchSize;
    private final long leaseSeconds;

    @PostConstruct
        // jakarta.annotation.PostConstruct
    void started() { System.out.println("worker ready: " + workerId); }

    @PreDestroy
        // jakarta.annotation.PreDestroy
    void stopping() { System.out.println("worker stopping: " + workerId); }

    public DeliveryWorker(@Value("${worker.id:worker-A}") String workerId,
                          DeliveryRepository repository,
                          WebhookSender sender,
                          RetryPolicy retryPolicy, LongSupplier clock,
                          @Value("${worker.batch-size:10}")int batchSize,
                          @Value("${worker.lease-seconds:30}") long leaseSeconds) {
        if (workerId == null || workerId.isBlank())
            throw new IllegalArgumentException("workerId must not be blank, got: " + workerId);
        if (batchSize <= 0) throw new IllegalArgumentException("batchSize must be > 0, got: " + batchSize);
        if (leaseSeconds <= 0) throw new IllegalArgumentException("leaseSeconds must be > 0, got: " + leaseSeconds);
        this.workerId = workerId;
        this.repository = Objects.requireNonNull(repository, "repository");
        this.sender = Objects.requireNonNull(sender, "sender");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.batchSize = batchSize;
        this.leaseSeconds = leaseSeconds;
    }

    /** Releases expired claims, claims one batch and processes it. Returns how many were processed. */
    public int runOnce() {
        releaseExpiredLeasesSafely();

        List<ClaimedDelivery> claimed =
                repository.claimDue(workerId, clock.getAsLong(), batchSize, leaseSeconds);

        int processed = 0;
        for (ClaimedDelivery delivery : claimed) {
            try {
                process(delivery);
                processed++;
            } catch (RuntimeException e) {
                // isolate: one bad delivery must not stop the rest of the batch
                log("delivery " + delivery.deliveryId() + " failed", e);
            }
        }
        return processed;
    }

    /** A failed reaper must not stop deliveries: log it and carry on. */
    private void releaseExpiredLeasesSafely() {
        try {
            int released = repository.releaseExpiredLeases(clock.getAsLong());
            if (released > 0) {
                System.out.println(workerId + ": released " + released + " expired claim(s)");
            }
        } catch (RuntimeException e) {
            log("releasing expired leases failed", e);
        }
    }

    private void process(ClaimedDelivery delivery) {
        int status = sender.send(delivery);
        long id = delivery.deliveryId();
        switch (outcomeOf(status)) {
            case SUCCESS -> repository.recordSuccess(id, workerId, status);
            case RETRY -> {
                if (retryPolicy.shouldRetry(delivery.attempt(), delivery.maxAttempts())) {
                    long nextDue = clock.getAsLong() + retryPolicy.delaySeconds(delivery.attempt());
                    repository.recordRetry(id, workerId, status, nextDue);
                } else {
                    repository.recordGiveUp(id, workerId, status);
                }
            }
            case GIVE_UP -> repository.recordGiveUp(id, workerId, status);
        }
    }

    private static DeliveryOutcome outcomeOf(int status) {
        return (status == -1) ? DeliveryOutcome.RETRY : StatusClassifier.decide(status);
    }

    private void log(String what, RuntimeException e) {
        String cause = (e.getCause() != null) ? " | cause: " + e.getCause().getMessage() : "";
        System.err.println(workerId + ": " + what + ": " + e.getMessage() + cause);
    }
}