package org.learning.webhook.db;

import java.sql.DriverManager;
import java.time.Instant;

public final class DbDemo {
    public static void main(String[] args) {
        // 1. the ONLY place that knows where the database is
        ConnectionSource source = () -> DriverManager.getConnection(
                System.getenv("DB_URL"),
                System.getenv("DB_USER"),
                System.getenv("DB_PASSWORD"));

        // 2. hand it to the repository
        JdbcDeliveryRepository repo = new JdbcDeliveryRepository(source);

        // 3. use it
        long now = Instant.now().getEpochSecond();
        System.out.println("Due: " + repo.findDue(now, 10));
        System.out.println("Event exists: " + repo.eventExists("evt_1001"));
        System.out.println("Safe, with attack string: " + repo.eventExists("x' OR '1'='1"));   // predict!
        System.out.println("Status of delivery 2: " + repo.findHttpStatus(2));                 // RETRY 503
        System.out.println("Status of delivery 3: " + repo.findHttpStatus(3));
    }
}