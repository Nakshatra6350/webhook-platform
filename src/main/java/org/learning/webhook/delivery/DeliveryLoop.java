package org.learning.webhook.delivery;

import org.learning.webhook.schedule.RetryScheduler;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class DeliveryLoop implements Runnable{
    private volatile boolean running = true;
    private final RetryScheduler scheduler;
    private final Consumer<ScheduledDelivery> handler;
    private final LongSupplier clock;
    private final Executor executor;
    private final DeliveryStats stats;

    public DeliveryLoop(RetryScheduler scheduler, Consumer<ScheduledDelivery> handler, LongSupplier clock, Executor executor, DeliveryStats stats) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.stats = Objects.requireNonNull(stats, "stats");;
    }

    public void stop(){
        running = false;
    }


    @Override
    public void run() {
        while (running){
            List<ScheduledDelivery> dueDeliveries = scheduler.pollDue(clock.getAsLong());
            for(ScheduledDelivery delivery : dueDeliveries){
                try{
                    executor.execute(() -> {
                        try{
                            handler.accept(delivery);
                            stats.recordSuccess();
                        }catch (RuntimeException e){
                            stats.recordFailure(delivery.endpointId());
                            System.err.println("Delivery " + delivery.eventId() + " failed: " + e.getMessage());
                        }
                    });
                }catch (RejectedExecutionException e){
                    boolean rescheduled = scheduler.schedule(delivery);

                    if (!rescheduled) {
                        stats.recordDropped();
                        System.err.println(
                                "Delivery dropped: " + delivery.eventId()
                                        + " — executor and scheduler are full"
                        );
                    }
                }
            }

            try{
                Thread.sleep(10);
            }catch (InterruptedException e){
                Thread.currentThread().interrupt();
                break;
            }
        }
    }
}
