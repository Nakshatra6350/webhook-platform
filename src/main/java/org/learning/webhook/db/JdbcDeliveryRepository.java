package org.learning.webhook.db;

import org.learning.webhook.error.WebhookException;
import org.learning.webhook.model.DeliveryOutcome;
import org.learning.webhook.model.StatusClassifier;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.sql.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class JdbcDeliveryRepository {
    private final ConnectionSource connectionSource;
    private static final int MAX_TRANSACTION_ATTEMPTS = 3;

    private static final int[] RETRY_DELAYS_MS = {50, 100};

    public JdbcDeliveryRepository(ConnectionSource connectionSource) {
        this.connectionSource = Objects.requireNonNull(connectionSource, "connectionSource");
    }

    public List<ScheduledDelivery> findDue(long nowEpochSeconds, int limit){
        if(limit <= 0){
            throw new IllegalArgumentException("Limit cannot be 0, got : " + limit);
        }
        try(Connection connection = connectionSource.get();
            PreparedStatement preparedStatement = connection.prepareStatement(
                    "SELECT e.event_id, d.endpoint_id, d.attempt, d.due_at " +
                            "FROM deliveries d JOIN events e on e.id = d.event_id " +
                            "WHERE d.status = 'PENDING' AND d.due_at <= ? " +
                            "ORDER BY d.due_at, d.id " +
                            "LIMIT ?")){

            LocalDateTime ldt = LocalDateTime.ofEpochSecond(nowEpochSeconds, 0, ZoneOffset.UTC);

            preparedStatement.setObject(1, ldt);
            preparedStatement.setInt(2, limit);

            try(ResultSet rs = preparedStatement.executeQuery()){
                List<ScheduledDelivery> scheduledDeliveriesList = new ArrayList<>();
                while(rs.next()){
                    String eventId = rs.getString("event_id");
                    long endpointId = rs.getLong("endpoint_id");
                    int attempt = rs.getInt("attempt");
                    LocalDateTime dueAt = rs.getObject("due_at", LocalDateTime.class);
                    long epoch = dueAt.toEpochSecond(ZoneOffset.UTC);
                    ScheduledDelivery scheduledDelivery = new ScheduledDelivery(eventId, String.valueOf(endpointId), attempt, epoch);
                    scheduledDeliveriesList.add(scheduledDelivery);
                }
                return scheduledDeliveriesList;
            }
        } catch (SQLException e) {
            throw new WebhookException("findDue failed", e);
        }
    }

    public boolean eventExists(String eventId){
        try(Connection connection = connectionSource.get();
            PreparedStatement ps = connection.prepareStatement(
                    "SELECT 1 FROM events WHERE event_id = ? LIMIT 1")) {

            ps.setString(1, eventId);
            try(ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            throw new WebhookException("eventExists failed", e);
        }
    }

    public Integer findHttpStatus(long deliveryId){
        try(Connection connection = connectionSource.get();
            PreparedStatement ps = connection.prepareStatement(
                    "SELECT http_status FROM deliveries WHERE id = ?")) {
            ps.setLong(1, deliveryId);
            try(ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("No delivery with id " + deliveryId);
                }
                int status = rs.getInt("http_status");
                return rs.wasNull() ? null : status;
                // another way : rs.getObject("http_status", Integer.class)
            }
        } catch (SQLException e) {
            throw new WebhookException("findHttpStatus failed", e);
        }
    }

    private static final String MARK_RETRY_SQL =
            "UPDATE deliveries " +
                    "SET status = 'RETRY', http_status = ?, claimed_by = NULL, lease_until = NULL " +
                    "WHERE id = ? AND status = 'IN_FLIGHT'";

    private static final String INSERT_NEXT_ATTEMPT_SQL =
            "INSERT INTO deliveries (event_id, endpoint_id, attempt, status, due_at) " +
                    "SELECT event_id, endpoint_id, attempt + 1, 'PENDING', ? " +
                    "FROM deliveries WHERE id = ?";

    public void recordRetry(long deliveryId, int httpStatus, long nextDueEpochSeconds) {
        if (nextDueEpochSeconds <= 0) {
            throw new IllegalArgumentException("nextDueEpochSeconds must be > 0, got: " + nextDueEpochSeconds);
        }

        inTransaction("recordRetry", connection -> {
            try (PreparedStatement markRetry = connection.prepareStatement(MARK_RETRY_SQL);
                 PreparedStatement insertNext = connection.prepareStatement(INSERT_NEXT_ATTEMPT_SQL)) {

                // ① finish the current attempt, only if it's still ours
                setHttpStatus(markRetry, 1, httpStatus);
                markRetry.setLong(2, deliveryId);
                int updated = markRetry.executeUpdate();
                if (updated != 1) {
                    throw new WebhookException("Delivery " + deliveryId
                            + " is not IN_FLIGHT (updated " + updated + " rows)");
                }

                // ② create the next attempt
                insertNext.setObject(1, LocalDateTime.ofEpochSecond(nextDueEpochSeconds, 0, ZoneOffset.UTC));
                insertNext.setLong(2, deliveryId);
                int inserted = insertNext.executeUpdate();
                if (inserted != 1) {
                    throw new WebhookException("Next attempt not created for delivery " + deliveryId);
                }

                return null;                                       // COMMIT: both, or...
            }
        });
    }

    private static final String MARK_SUCCESS_SQL =
            "UPDATE deliveries " +
                    "SET status = 'SUCCESS', http_status = ?, claimed_by = NULL, lease_until = NULL " +
                    "WHERE id = ? AND status = 'IN_FLIGHT'";

    public void recordSuccess(long deliveryId, int httpStatus){
        if (StatusClassifier.decide(httpStatus) != DeliveryOutcome.SUCCESS) {
            throw new IllegalArgumentException("recordSuccess needs a 2xx status, got: " + httpStatus);
        }
        try(Connection connection = connectionSource.get();
            PreparedStatement markSuccess = connection.prepareStatement(MARK_SUCCESS_SQL)){
            markSuccess.setInt(1, httpStatus);
            markSuccess.setLong(2, deliveryId);

            int updated = markSuccess.executeUpdate();
            if (updated != 1) {
                throw new WebhookException("Delivery " + deliveryId
                        + " is not IN_FLIGHT (updated " + updated + " rows)");
            }
        }catch (SQLException e) {
            throw new WebhookException("recordSuccess failed for delivery " + deliveryId, e);
        }
    }

    private static final String SELECT_DUE_FOR_CLAIM_SQL =
            "SELECT d.id, e.event_id, d.endpoint_id, d.attempt, ep.url " +
                    "FROM deliveries d FORCE INDEX (idx_status_due) " +
                    "JOIN events e ON e.id = d.event_id " +
                    "JOIN endpoints ep ON ep.id = d.endpoint_id " +
                    "WHERE d.status = 'PENDING' AND d.due_at <= ? " +
                    "ORDER BY d.due_at, d.id " +
                    "LIMIT ? " +
                    "FOR UPDATE OF d SKIP LOCKED";

    private static final String MARK_IN_FLIGHT_SQL_PREFIX =
            "UPDATE deliveries d JOIN endpoints ep ON ep.id = d.endpoint_id " +
                    "SET d.status = 'IN_FLIGHT', d.claimed_by = ?, d.lease_until = ?, d.target_url = ep.url " +
                    "WHERE d.id IN (";

    public List<ClaimedDelivery> claimDue(String workerId, long nowEpochSeconds, int limit, long leaseSeconds) {
        if (workerId == null || workerId.isBlank()) throw new IllegalArgumentException("workerId must not be blank, got: " + workerId);
        if (nowEpochSeconds <= 0) throw new IllegalArgumentException("nowEpochSeconds must be > 0, got: " + nowEpochSeconds);
        if (limit <= 0) throw new IllegalArgumentException("limit must be > 0, got: " + limit);
        if (leaseSeconds <= 0) throw new IllegalArgumentException("leaseSeconds must be > 0, got: " + leaseSeconds);

        return inTransaction("claimDue", connection -> {
            List<ClaimedDelivery> claimed = selectDueForClaim(connection, nowEpochSeconds, limit);
            if (!claimed.isEmpty()) {
                markInFlight(connection, claimed, workerId, nowEpochSeconds + leaseSeconds);   // ← now + lease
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
                            rs.getString("url")));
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
                ps.setLong(index++, delivery.deliveryId());          // 3, 4, 5, ...
            }
            int updated = ps.executeUpdate();
            if (updated != claimed.size()) {
                throw new WebhookException("Claimed " + claimed.size() + " deliveries but marked " + updated);
            }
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
                    throw e;                                   // RuntimeException passes straight out
                }
            } catch (SQLException e) {
                if (!committed && isTransient(e) && attempt < MAX_TRANSACTION_ATTEMPTS) {
                    sleepBeforeRetry(operation, attempt);
                    continue;                                  // whole transaction again, fresh connection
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
            Thread.sleep(RETRY_DELAYS_MS[attempt - 1]);          // 50 ms, then 100 ms
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WebhookException(operation + " interrupted while retrying", e);
        }
    }
}
