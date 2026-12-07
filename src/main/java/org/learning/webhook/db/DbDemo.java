package org.learning.webhook.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.DriverManager;
import java.time.Instant;

public final class DbDemo {

    private static final int CALLS = 200;

    private DbDemo() { }

    private static final int TEST = 5;

    public static void main(String[] args) {
        String url = requiredEnv("DB_URL");
        String user = requiredEnv("DB_USER");
        String password = requiredEnv("DB_PASSWORD");

        // Old way: open a brand-new connection on every call
//        ConnectionSource direct = () -> DriverManager.getConnection(url, user, password);
//        timeCalls("DriverManager", new JdbcDeliveryRepository(direct));

        // Pool: created ONCE for the whole program, closed at the end
        try (HikariDataSource dataSource = createPool(url, user, password)) {
            JdbcDeliveryRepository repo = new JdbcDeliveryRepository(dataSource::getConnection);
//            timeCalls("HikariCP pool", new JdbcDeliveryRepository(pooled));
            long now = Instant.now().getEpochSecond();

            switch (TEST) {
                case 1, 2, 3 -> run("Test " + TEST, () -> repo.recordRetry(3, 503, now + 4));
                case 4       -> run("Test 4", () -> repo.recordRetry(3, -1, now + 4));
                case 5 -> {
                    run("Test 5a", () -> repo.recordSuccess(4, 200));
                    run("Test 5b", () -> repo.recordSuccess(4, 200));
                    run("Test 5c", () -> repo.recordSuccess(4, 503));
                }
                default -> System.out.println("Unknown test " + TEST);
            }
        }
    }

    private static HikariDataSource createPool(String url, String user, String password) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(10);
        config.setPoolName("webhook-pool");
        return new HikariDataSource(config);
    }

    private static void timeCalls(String label, JdbcDeliveryRepository repo) {
        repo.eventExists("evt_1001");                 // warm-up: not measured

        long start = System.nanoTime();
        for (int i = 0; i < CALLS; i++) {
            repo.eventExists("evt_1001");
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        System.out.printf("%-14s %d calls in %d ms (%.2f ms per call)%n",
                label, CALLS, elapsedMs, (double) elapsedMs / CALLS);
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing environment variable: " + name);
        }
        return value;
    }

    private static void run(String label, Runnable action) {
        try {
            action.run();
            System.out.println(label + " → OK");
        } catch (RuntimeException e) {
            String cause = (e.getCause() != null) ? " | cause: " + e.getCause().getMessage() : "";
            System.out.println(label + " → FAILED: " + e.getMessage() + cause);
        }
    }
}