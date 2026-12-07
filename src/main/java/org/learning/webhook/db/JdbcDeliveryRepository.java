package org.learning.webhook.db;

import org.learning.webhook.error.WebhookException;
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
}
