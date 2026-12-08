package org.learning.webhook.db;

public record ClaimedDelivery(long deliveryId, String eventId, long endpointId, int attempt, String url, int maxAttempts) {
    public ClaimedDelivery {
        if (deliveryId <= 0) throw new IllegalArgumentException("deliveryId must be > 0, got: " + deliveryId);
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("eventId must not be blank, got: " + eventId);
        if (endpointId <= 0) throw new IllegalArgumentException("endpointId must be > 0, got: " + endpointId);
        if (attempt <= 0) throw new IllegalArgumentException("attempt must be > 0, got: " + attempt);
        if (maxAttempts <= 0) throw new IllegalArgumentException("maxAttempts must be > 0, got: " + maxAttempts);
        if (url == null || url.isBlank()) throw new IllegalArgumentException("url must not be blank, got: " + url);
    }
}
