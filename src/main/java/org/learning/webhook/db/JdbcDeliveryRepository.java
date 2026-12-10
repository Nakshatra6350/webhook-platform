package org.learning.webhook.db;

import org.learning.webhook.error.WebhookException;
import org.learning.webhook.model.DeliveryOutcome;
import org.learning.webhook.model.StatusClassifier;
import org.springframework.stereotype.Repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

@Repository
public final class JdbcDeliveryRepository implements DeliveryRepository {

    private static final int MAX_TRANSACTION_ATTEMPTS = 3;
    private static final int[] RETRY_DELAYS_MS = {50, 100};

    // ---------------------------------------------------------------- SQL

    private static final String SELECT_DUE_FOR_CLAIM_SQL = """
            SELECT d.id, e.event_id, d.endpoint_id, d.attempt, ep.url, ep.max_attempts
            FROM deliveries d FORCE INDEX (idx_status_due)
            JOIN events e ON e.id = d.event_id
            JOIN endpoints ep ON ep.id = d.endpoint_id
            WHERE d.status = 'PENDING' AND d.due_at <= ?
            ORDER BY d.due_at, d.id
            LIMIT ?
            FOR UPDATE OF d SKIP LOCKED
            """;

    private static final String MARK_IN_FLIGHT_SQL_PREFIX = """
            UPDATE deliveries d JOIN endpoints ep ON ep.id = d.endpoint_id
            SET d.status = 'IN_FLIGHT', d.claimed_by = ?, d.lease_until = ?, d.target_url = ep.url
            WHERE d.id IN (""";

    private static final String MARK_SUCCESS_SQL = """
            UPDATE deliveries
            SET status = 'SUCCESS', http_status = ?, claimed_by = NULL, lease_until = NULL
            WHERE id = ? AND status = 'IN_FLIGHT' AND claimed_by = ?
            """;

    private static final String MARK_RETRY_SQL = """
            UPDATE deliveries
            SET status = 'RETRY', http_status = ?, claimed_by = NULL, lease_until = NULL
            WHERE id = ? AND status = 'IN_FLIGHT' AND claimed_by = ?
            """;

    private static final String MARK_GIVE_UP_SQL = """
            UPDATE deliveries
            SET status = 'GIVE_UP', http_status = ?, claimed_by = NULL, lease_until = NULL
            WHERE id = ? AND status = 'IN_FLIGHT' AND claimed_by = ?
            """;

    private static final String INSERT_NEXT_ATTEMPT_SQL = """
            INSERT INTO deliveries (event_id, endpoint_id, attempt, status, due_at)
            SELECT event_id, endpoint_id, attempt + 1, 'PENDING', ?
            FROM deliveries WHERE id = ?
            """;

    private static final String RELEASE_EXPIRED_LEASES_SQL = """
            UPDATE deliveries
            SET status = 'PENDING', claimed_by = NULL, lease_until = NULL
            WHERE status = 'IN_FLIGHT' AND lease_until < ?
            """;

    private static final String EVENT_EXISTS_SQL = """
            SELECT 1 FROM events WHERE event_id = ? LIMIT 1
            """;

    private static final String FIND_HTTP_STATUS_SQL = """
            SELECT http_status FROM deliveries WHERE id = ?
            """;

    // ---------------------------------------------------------------- state

    private final ConnectionSource connectionSource;

    public JdbcDeliveryRepository(ConnectionSource connectionSource) {
        this.connectionSource = Objects.requireNonNull(connectionSource, "connectionSource");
    }

    // ---------------------------------------------------------------- claiming

    @Override
    public List<ClaimedDelivery> claimDue(String workerId, long nowEpochSeconds, int limit, long leaseSeconds) {
        requireWorkerId(workerId);
        if (nowEpochSeconds <= 0) throw new IllegalArgumentException("nowEpochSeconds must be > 0, got: " + nowEpochSeconds);
        if (limit <= 0) throw new IllegalArgumentException("limit must be > 0, got: " + limit);
        if (leaseSeconds <= 0) throw new IllegalArgumentException("leaseSeconds must be > 0, got: " + leaseSeconds);

        return inTransaction("claimDue", connection -> {
            List<ClaimedDelivery> claimed = selectDueForClaim(connection, nowEpochSeconds, limit);
            if (!claimed.isEmpty()) {
                markInFlight(connection, claimed, workerId, nowEpochSeconds + leaseSeconds);
            }
            return claimed;
        });
    }

    private List<ClaimedDelivery> selectDueForClaim(Connection connection, long nowEpochSeconds, int limit)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(SELECT_DUE_FOR_CLAIM_SQL)) {
            ps.setObject(1, toUtc(nowEpochSeconds));
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                List<ClaimedDelivery> result = new ArrayList<>();
                while (rs.next()) {
                    result.add(new ClaimedDelivery(
                            rs.getLong("id"),
                            rs.getString("event_id"),
                            rs.getLong("endpoint_id"),
                            rs.getInt("attempt"),
                            rs.getString("url"),
                            rs.getInt("max_attempts")));
                }
                return result;
            }
        }
    }

    private void markInFlight(Connection connection, List<ClaimedDelivery> claimed,
                              String workerId, long leaseUntilEpochSeconds) throws SQLException {
        String placeholders = String.join(", ", Collections.nCopies(claimed.size(), "?"));
        try (PreparedStatement ps = connection.prepareStatement(MARK_IN_FLIGHT_SQL_PREFIX + placeholders + ")")) {
            int index = 1;
            ps.setString(index++, workerId);
            ps.setObject(index++, toUtc(leaseUntilEpochSeconds));
            for (ClaimedDelivery delivery : claimed) {
                ps.setLong(index++, delivery.deliveryId());
            }
            int updated = ps.executeUpdate();
            if (updated != claimed.size()) {
                throw new WebhookException("Claimed " + claimed.size() + " deliveries but marked " + updated);
            }
        }
    }

    // ---------------------------------------------------------------- recording results

    @Override
    public void recordSuccess(long deliveryId, String workerId, int httpStatus) {
        requireWorkerId(workerId);
        if (StatusClassifier.decide(httpStatus) != DeliveryOutcome.SUCCESS) {
            throw new IllegalArgumentException("recordSuccess needs a 2xx status, got: " + httpStatus);
        }
        try (Connection connection = connectionSource.get()) {
            markFinished(connection, MARK_SUCCESS_SQL, deliveryId, workerId, httpStatus);
        } catch (SQLException e) {
            throw new WebhookException("recordSuccess failed for delivery " + deliveryId, e);
        }
    }

    @Override
    public void recordRetry(long deliveryId, String workerId, int httpStatus, long nextDueEpochSeconds) {
        requireWorkerId(workerId);
        requireNotSuccess(httpStatus, "retry");
        if (nextDueEpochSeconds <= 0) {
            throw new IllegalArgumentException("nextDueEpochSeconds must be > 0, got: " + nextDueEpochSeconds);
        }

        inTransaction("recordRetry", connection -> {
            // ① finish the current attempt, only if it's still OUR claim
            markFinished(connection, MARK_RETRY_SQL, deliveryId, workerId, httpStatus);

            // ② create the next attempt
            try (PreparedStatement insertNext = connection.prepareStatement(INSERT_NEXT_ATTEMPT_SQL)) {
                insertNext.setObject(1, toUtc(nextDueEpochSeconds));
                insertNext.setLong(2, deliveryId);
                int inserted = insertNext.executeUpdate();
                if (inserted != 1) {
                    throw new WebhookException("Next attempt not created for delivery " + deliveryId);
                }
            }
            return null;
        });
    }

    @Override
    public void recordGiveUp(long deliveryId, String workerId, int httpStatus) {
        requireWorkerId(workerId);
        requireNotSuccess(httpStatus, "give-up");
        try (Connection connection = connectionSource.get()) {
            markFinished(connection, MARK_GIVE_UP_SQL, deliveryId, workerId, httpStatus);
        } catch (SQLException e) {
            throw new WebhookException("recordGiveUp failed for delivery " + deliveryId, e);
        }
    }

    /** One guarded UPDATE: succeeds only if the row is IN_FLIGHT and claimed by this worker (fencing check). */
    private static void markFinished(Connection connection, String sql, long deliveryId,
                                     String workerId, int httpStatus) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            setHttpStatus(ps, 1, httpStatus);
            ps.setLong(2, deliveryId);
            ps.setString(3, workerId);
            int updated = ps.executeUpdate();
            if (updated != 1) {
                throw new WebhookException("Delivery " + deliveryId + " is not IN_FLIGHT for " + workerId
                        + " (updated " + updated + " rows): claim lost or already recorded");
            }
        }
    }

    // ---------------------------------------------------------------- reaper

    @Override
    public int releaseExpiredLeases(long nowEpochSeconds) {
        if (nowEpochSeconds <= 0) {
            throw new IllegalArgumentException("nowEpochSeconds must be > 0, got: " + nowEpochSeconds);
        }
        try (Connection connection = connectionSource.get();
             PreparedStatement release = connection.prepareStatement(RELEASE_EXPIRED_LEASES_SQL)) {
            release.setObject(1, toUtc(nowEpochSeconds));
            return release.executeUpdate();          // a sweep: 0, 1 or many are all fine
        } catch (SQLException e) {
            throw new WebhookException("releaseExpiredLeases failed", e);
        }
    }

    // ---------------------------------------------------------------- small lookups (used by DbDemo)

    public boolean eventExists(String eventId) {
        try (Connection connection = connectionSource.get();
             PreparedStatement ps = connection.prepareStatement(EVENT_EXISTS_SQL)) {
            ps.setString(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            throw new WebhookException("eventExists failed", e);
        }
    }

    public Integer findHttpStatus(long deliveryId) {
        try (Connection connection = connectionSource.get();
             PreparedStatement ps = connection.prepareStatement(FIND_HTTP_STATUS_SQL)) {
            ps.setLong(1, deliveryId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("No delivery with id " + deliveryId);
                }
                return rs.getObject("http_status", Integer.class);   // real null for NULL
            }
        } catch (SQLException e) {
            throw new WebhookException("findHttpStatus failed", e);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static void requireWorkerId(String workerId) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId must not be blank, got: " + workerId);
        }
    }

    private static void requireNotSuccess(int httpStatus, String what) {
        if (httpStatus != -1 && StatusClassifier.decide(httpStatus) == DeliveryOutcome.SUCCESS) {
            throw new IllegalArgumentException("A 2xx status can't be a " + what + ", got: " + httpStatus);
        }
    }

    private static LocalDateTime toUtc(long epochSeconds) {
        return LocalDateTime.ofEpochSecond(epochSeconds, 0, ZoneOffset.UTC);
    }

    private static void setHttpStatus(PreparedStatement ps, int index, int httpStatus) throws SQLException {
        if (httpStatus == -1) {
            ps.setNull(index, Types.SMALLINT);     // no response → honest NULL
        } else {
            ps.setInt(index, httpStatus);
        }
    }

    private <T> T inTransaction(String operation, SqlWork<T> work) {
        for (int attempt = 1; attempt <= MAX_TRANSACTION_ATTEMPTS; attempt++) {
            boolean committed = false;
            try (Connection connection = connectionSource.get()) {
                connection.setAutoCommit(false);
                try {
                    T result = work.run(connection);
                    connection.commit();
                    committed = true;
                    return result;
                } catch (SQLException | RuntimeException e) {
                    rollbackQuietly(connection, e);
                    throw e;
                }
            } catch (SQLException e) {
                if (!committed && isTransient(e) && attempt < MAX_TRANSACTION_ATTEMPTS) {
                    sleepBeforeRetry(operation, attempt);
                    continue;
                }
                throw new WebhookException(operation + " failed after " + attempt + " attempt(s)", e);
            }
        }
        throw new IllegalStateException("unreachable: loop always returns or throws");
    }

    private static boolean isTransient(SQLException e) {
        return e.getErrorCode() == 1213     // deadlock
                || e.getErrorCode() == 1205;    // lock wait timeout
    }

    private static void rollbackQuietly(Connection connection, Exception original) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            original.addSuppressed(rollbackFailure);
        }
    }

    private static void sleepBeforeRetry(String operation, int attempt) {
        try {
            Thread.sleep(RETRY_DELAYS_MS[attempt - 1]);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WebhookException(operation + " interrupted while retrying", e);
        }
    }
}