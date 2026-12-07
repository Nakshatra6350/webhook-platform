package org.learning.webhook.db;

import org.learning.webhook.error.WebhookException;
import org.learning.webhook.model.DeliveryOutcome;
import org.learning.webhook.model.StatusClassifier;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.sql.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class JdbcDeliveryRepository {
    private final ConnectionSource connectionSource;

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
        try (Connection connection = connectionSource.get()) {
            connection.setAutoCommit(false);                                  // START TRANSACTION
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

                connection.commit();                                          // COMMIT: both, or...
            } catch (SQLException | RuntimeException e) {
                connection.rollback();                                        // ...neither
                throw e;                                                      // re-throw as-is
            }
        } catch (SQLException e) {
            throw new WebhookException("recordRetry failed for delivery " + deliveryId, e);
        }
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


    private static void setHttpStatus(PreparedStatement ps, int index, int httpStatus) throws SQLException {
        if (httpStatus == -1) {
            ps.setNull(index, Types.SMALLINT);     // no response → honest NULL
        } else {
            ps.setInt(index, httpStatus);
        }
    }
}
