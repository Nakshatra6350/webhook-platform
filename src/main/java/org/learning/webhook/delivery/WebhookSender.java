package org.learning.webhook.delivery;

import org.learning.webhook.db.ClaimedDelivery;

public interface WebhookSender {
    /** Returns the HTTP status, or -1 if no response (timeout, connection refused). */
    int send(ClaimedDelivery delivery);
}
