package org.learning.webhook.db;

import java.util.List;

/** What a delivery worker needs from storage. */
public interface DeliveryRepository {

    /** Claims up to {@code limit} due deliveries for {@code workerId}, leased for {@code leaseSeconds}. */
    List<ClaimedDelivery> claimDue(String workerId, long nowEpochSeconds, int limit, long leaseSeconds);

    /** Marks a delivery SUCCESS, only if it is still IN_FLIGHT and claimed by {@code workerId}. */
    void recordSuccess(long deliveryId, String workerId, int httpStatus);

    /** Marks a delivery RETRY and creates the next attempt, atomically, only if still claimed by {@code workerId}. */
    void recordRetry(long deliveryId, String workerId, int httpStatus, long nextDueEpochSeconds);

    /** Marks a delivery GIVE_UP, only if it is still IN_FLIGHT and claimed by {@code workerId}. */
    void recordGiveUp(long deliveryId, String workerId, int httpStatus);

    /** Returns expired claims to PENDING. Returns how many were released (0 is normal). */
    int releaseExpiredLeases(long nowEpochSeconds);
}