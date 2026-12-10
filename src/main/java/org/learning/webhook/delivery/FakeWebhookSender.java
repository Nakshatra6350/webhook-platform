package org.learning.webhook.delivery;

import org.learning.webhook.db.ClaimedDelivery;
import org.springframework.beans.factory.annotation.Qualifier;

import java.util.Objects;
import java.util.function.ToIntFunction;

public final class FakeWebhookSender implements WebhookSender{
    private final ToIntFunction<ClaimedDelivery> statusProvider;

    public FakeWebhookSender(ToIntFunction<ClaimedDelivery> statusProvider) {
        this.statusProvider = Objects.requireNonNull(statusProvider, "statusProvider");
    }

    @Override
    public int send(ClaimedDelivery delivery) {
        return statusProvider.applyAsInt(delivery);
    }
}
