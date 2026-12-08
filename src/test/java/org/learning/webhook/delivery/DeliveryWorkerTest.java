package org.learning.webhook.delivery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.learning.webhook.db.ClaimedDelivery;
import org.learning.webhook.retry.ExponentialBackoff;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class DeliveryWorkerTest {
    private static final LongSupplier FIXED_CLOCK = () -> 1_000L;
    private static ClaimedDelivery delivery(long id, int attempt, int maxAttempts) {
        return new ClaimedDelivery(id, "evt_" + id, 1, attempt, "https://example.test/hook", maxAttempts);
    }

    private static DeliveryWorker worker(RecordingDeliveryRepository repo, WebhookSender sender) {
        return new DeliveryWorker("test-worker", repo, sender,
                new ExponentialBackoff(60), FIXED_CLOCK, 10, 30);
    }

    private static List<String> runOneDelivery(int attempt, int maxAttempts, int status) {
        RecordingDeliveryRepository repo =
                new RecordingDeliveryRepository(List.of(delivery(1, attempt, maxAttempts)));
        worker(repo, new FakeWebhookSender(d -> status)).runOnce();
        return repo.calls();
    }

    // ---------- tests 1 to 7: what gets recorded for each outcome ----------

    @ParameterizedTest(name = "attempt {0} of {1}, status {2} -> {3}")
    @CsvSource({
            "1, 5,  200, success 1 200",
            "1, 5,  503, retry 1 503 1001",
            "3, 5,  503, retry 1 503 1004",
            "5, 5,  503, giveUp 1 503",
            "1, 5,  404, giveUp 1 404",
            "2, 5,   -1, retry 1 -1 1002",
            "5, 5,   -1, giveUp 1 -1"
    })
    void recordsTheRightOutcome(int attempt, int maxAttempts, int status, String expectedCall) {
        assertEquals(List.of(expectedCall), runOneDelivery(attempt, maxAttempts, status));
    }

    // ---------- test 8: nothing due ----------

    @Test
    void doesNothingWhenNothingIsDue() {
        AtomicInteger sends = new AtomicInteger();
        RecordingDeliveryRepository repo = new RecordingDeliveryRepository(List.of());
        WebhookSender countingSender = new FakeWebhookSender(d -> {
            sends.incrementAndGet();
            return 200;
        });

        int processed = worker(repo, countingSender).runOnce();

        assertEquals(0, processed);
        assertEquals(List.of(), repo.calls());
        assertEquals(0, sends.get(), "sender must not be called when nothing was claimed");
    }

    // ---------- test 9: one failure must not stop the batch ----------

    @Test
    void oneFailedDeliveryDoesNotStopTheRest() {
        RecordingDeliveryRepository repo = new RecordingDeliveryRepository(
                List.of(delivery(1, 1, 5), delivery(2, 1, 5)),
                Set.of(1L));                                  // recordSuccess throws for delivery 1

        int processed = worker(repo, new FakeWebhookSender(d -> 200)).runOnce();

        assertEquals(1, processed);
        assertEquals(List.of("success 2 200"), repo.calls());
    }

    // ---------- bonus: the constructor rejects bad input ----------

    @Test
    void rejectsInvalidConfiguration() {
        RecordingDeliveryRepository repo = new RecordingDeliveryRepository(List.of());
        WebhookSender sender = new FakeWebhookSender(d -> 200);
        ExponentialBackoff policy = new ExponentialBackoff(60);

        assertThrows(IllegalArgumentException.class,
                () -> new DeliveryWorker(" ", repo, sender, policy, FIXED_CLOCK, 10, 30));
        assertThrows(IllegalArgumentException.class,
                () -> new DeliveryWorker("w", repo, sender, policy, FIXED_CLOCK, 0, 30));
        assertThrows(NullPointerException.class,
                () -> new DeliveryWorker("w", null, sender, policy, FIXED_CLOCK, 10, 30));
    }

    @Test
    void runsTheReaperOncePerTick() {
        RecordingDeliveryRepository repo = new RecordingDeliveryRepository(List.of(delivery(1, 1, 5)));

        worker(repo, new FakeWebhookSender(d -> 200)).runOnce();

        assertEquals(1, repo.releaseCalls());
    }

    @Test
    void keepsDeliveringWhenTheReaperFails() {
        RecordingDeliveryRepository repo =
                new RecordingDeliveryRepository(List.of(delivery(1, 1, 5))).failingReleases();

        int processed = worker(repo, new FakeWebhookSender(d -> 200)).runOnce();

        assertEquals(1, processed);
        assertEquals(List.of("success 1 200"), repo.calls());
    }
}
