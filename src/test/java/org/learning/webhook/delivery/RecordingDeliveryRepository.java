package org.learning.webhook.delivery;

import org.learning.webhook.db.ClaimedDelivery;
import org.learning.webhook.db.DeliveryRepository;
import org.learning.webhook.error.WebhookException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Test stand-in for the database: hands out a fixed batch once, records every outcome. */
final class RecordingDeliveryRepository implements DeliveryRepository {

    private final List<ClaimedDelivery> toClaim;
    private final Set<Long> failOnSuccess;
    private final List<String> calls = new ArrayList<>();
    private boolean alreadyClaimed = false;
    private boolean failReleases = false;
    private int releaseCalls = 0;

    RecordingDeliveryRepository(List<ClaimedDelivery> toClaim) {
        this(toClaim, Set.of());
    }

    RecordingDeliveryRepository(List<ClaimedDelivery> toClaim, Set<Long> failOnSuccess) {
        this.toClaim = List.copyOf(toClaim);
        this.failOnSuccess = Set.copyOf(failOnSuccess);
    }

    /** Makes releaseExpiredLeases throw, to test that the worker keeps delivering. */
    RecordingDeliveryRepository failingReleases() {
        this.failReleases = true;
        return this;
    }

    @Override
    public List<ClaimedDelivery> claimDue(String workerId, long nowEpochSeconds, int limit, long leaseSeconds) {
        if (alreadyClaimed) {
            return List.of();
        }
        alreadyClaimed = true;
        return toClaim.stream().limit(limit).toList();
    }

    @Override
    public void recordSuccess(long deliveryId, String workerId, int httpStatus) {
        if (failOnSuccess.contains(deliveryId)) {
            throw new WebhookException("simulated failure recording success for delivery " + deliveryId);
        }
        calls.add("success " + deliveryId + " " + httpStatus);
    }

    @Override
    public void recordRetry(long deliveryId, String workerId, int httpStatus, long nextDueEpochSeconds) {
        calls.add("retry " + deliveryId + " " + httpStatus + " " + nextDueEpochSeconds);
    }

    @Override
    public void recordGiveUp(long deliveryId, String workerId, int httpStatus) {
        calls.add("giveUp " + deliveryId + " " + httpStatus);
    }

    @Override
    public int releaseExpiredLeases(long nowEpochSeconds) {
        releaseCalls++;
        if (failReleases) {
            throw new WebhookException("simulated failure releasing leases");
        }
        return 0;
    }

    List<String> calls() {
        return List.copyOf(calls);
    }

    int releaseCalls() {
        return releaseCalls;
    }
}