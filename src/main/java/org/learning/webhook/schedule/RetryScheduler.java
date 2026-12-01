package org.learning.webhook.schedule;

import java.util.*;
import java.util.stream.Collectors;

public final class RetryScheduler {
    private final int maxSize;
    private final PriorityQueue<ScheduledDelivery> deliveryPriorityQueue =
            new PriorityQueue<>(ScheduledDelivery.DUE_ORDER);

    public RetryScheduler(int maxSize) {

        if (maxSize <= 0) {
            throw new IllegalArgumentException(
                    "Maximum size must be greater than 0, got: " + maxSize
            );
        }

        this.maxSize = maxSize;
    }

    public synchronized boolean schedule(ScheduledDelivery delivery){
        Objects.requireNonNull(delivery, "delivery");
        if (deliveryPriorityQueue.size() >= maxSize) {
            return false; // Returns false instead of throwing: a full scheduler is an expected condition under load, not a programming error. (That's the same offer vs add reasoning from BoundedQueue.)
        }
        return deliveryPriorityQueue.offer(delivery);
    }

    public synchronized Optional<ScheduledDelivery> peekNext(){
        return Optional.ofNullable(deliveryPriorityQueue.peek());
    }

    public synchronized Map<String, Long> countByEndpoint(){
        return deliveryPriorityQueue.stream().collect(Collectors.groupingBy(ScheduledDelivery::endpointId, Collectors.counting())); // because we are doing counting not ordering
    }

    public synchronized List<ScheduledDelivery> pollDue(long nowEpochSeconds){
        List<ScheduledDelivery> dueDeliveries = new ArrayList<>();

        while (!deliveryPriorityQueue.isEmpty()){
            ScheduledDelivery nextDelivery = deliveryPriorityQueue.peek();

            if (nextDelivery.dueAtEpochSeconds() > nowEpochSeconds) {
                break;
            }

            dueDeliveries.add(deliveryPriorityQueue.poll());
        }

        return dueDeliveries;
    }

    public synchronized int size() {
        return deliveryPriorityQueue.size();
    }
}
