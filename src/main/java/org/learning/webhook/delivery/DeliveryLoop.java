package org.learning.webhook.delivery;

import org.learning.webhook.schedule.RetryScheduler;
import org.learning.webhook.schedule.ScheduledDelivery;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class DeliveryLoop implements Runnable{
    private volatile boolean running = true;
    private final RetryScheduler scheduler;
    private final Consumer<ScheduledDelivery> handler;
    private final LongSupplier clock;

    public DeliveryLoop(RetryScheduler scheduler, Consumer<ScheduledDelivery> handler, LongSupplier clock) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public void stop(){
        running = false;
    }


    @Override
    public void run() {
        while (running){
            List<ScheduledDelivery> dueDeliveries = scheduler.pollDue(clock.getAsLong());
            for(ScheduledDelivery delivery : dueDeliveries){
                try {
                    handler.accept(delivery);
                } catch (RuntimeException e) {
                    // later: log it, and reschedule or dead-letter the delivery
                    System.err.println("Delivery " + delivery.eventId() + " failed: " + e.getMessage());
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
