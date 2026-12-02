package org.learning;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletionException;

public class CompletableFuturePractice {

    public static void main(String[] args) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            // Sequential: each join finishes before the next call starts.
            long sequentialStart = System.nanoTime();

            String sequential1 =
                    CompletableFuture.supplyAsync(() -> slowCall("one"), pool).join();
            String sequential2 =
                    CompletableFuture.supplyAsync(() -> slowCall("two"), pool).join();
            String sequential3 =
                    CompletableFuture.supplyAsync(() -> slowCall("three"), pool).join();

            long sequentialMs = elapsedMs(sequentialStart);
            System.out.println("Sequential: " + sequentialMs + " ms");
            System.out.println(sequential1 + ", " + sequential2 + ", " + sequential3);

            // Parallel: start all three before waiting.
            long parallelStart = System.nanoTime();

            CompletableFuture<String> f1 =
                    CompletableFuture.supplyAsync(() -> slowCall("one"), pool);

            CompletableFuture<String> f2 = CompletableFuture.<String>supplyAsync(() -> {
                slowCall("two");
                throw new IllegalStateException("simulated failure");
            }, pool).exceptionally(error -> "fallback");

            CompletableFuture<String> f3 =
                    CompletableFuture.supplyAsync(() -> slowCall("three"), pool);

            CompletableFuture.allOf(f1, f2, f3).join();

            long parallelMs = elapsedMs(parallelStart);
            System.out.println("Parallel: " + parallelMs + " ms");
            System.out.println(f1.join());
            System.out.println(f2.join());
            System.out.println(f3.join());

            // orTimeout completes the future exceptionally after 500 ms.
            CompletableFuture<String> timedCall =
                    CompletableFuture.supplyAsync(() -> {
                                sleep(2_000);
                                System.out.println("slow call finished anyway");
                                return "slow result";
                            }, pool)
                            .orTimeout(500, TimeUnit.MILLISECONDS)
                            .exceptionally(error -> "timed out");

            System.out.println("Timeout result: " + timedCall.join());

            // Keep main alive long enough to observe the underlying task finish.
            Thread.sleep(3_000);
        } finally {
            pool.shutdown();
        }
    }

    private static String slowCall(String name) {
        sleep(300);
        return name + " done";
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}