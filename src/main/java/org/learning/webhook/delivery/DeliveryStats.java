package org.learning.webhook.delivery;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

public final class DeliveryStats {

    // LongAdder reduces contention when many threads update the same counter.
    // sum() provides the total, so using LongAdder is chosed.
    private final LongAdder successful = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder dropped = new LongAdder();

    private final ConcurrentHashMap<String, LongAdder> failuresByEndpoint =
            new ConcurrentHashMap<>();

    public void recordSuccess(){
        successful.increment();
    }

    public void recordFailure(String endpointId){
        failed.increment();
        failuresByEndpoint.computeIfAbsent(endpointId, key -> new LongAdder()).increment();
    }

    public long getSuccessCount(){
        return successful.sum();
    }

    public long getFailedCount() {
        return failed.sum();
    }

    public void recordDropped() {
        dropped.increment();
    }

    public long getDroppedCount() {
        return dropped.sum();
    }

    public long getFailuresForEndpoint(String endpointId) {
        LongAdder counter = failuresByEndpoint.get(endpointId);
        return counter == null ? 0 : counter.sum();
    }

}
