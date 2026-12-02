package org.learning;

import java.util.concurrent.CountDownLatch;

public class DeadlockPractice {

    static class Account{
        private long balance;
        private final int id;

        public Account(long balance, int id) {
            this.balance = balance;
            this.id = id;
        }

        public void debit(long amount){
            if(this.balance < amount){
                throw new IllegalArgumentException("Can't debit, amount is greater than current balance, got: " + amount);
            }
            this.balance = balance - amount;
        }

        public void credit(long amount){
            this.balance = balance + amount;
        }

        public int id(){
            return id;
        }

        public synchronized long balance() {
            return balance;
        }
    }

    private static final CountDownLatch start = new CountDownLatch(1);

    public static void main(String []args) throws InterruptedException{
        Account a = new Account(10000,1);
        Account b = new Account(10000,2);

        Thread aToB = new Thread(() -> {
            await(start);
            for (int i = 0; i < 10_000; i++) {
                transfer(a, b, 1);
            }
            System.out.println("done");
        });

        Thread bToA = new Thread(() -> {
            await(start);
            for (int i = 0; i < 10_000; i++) {
                transfer(b, a, 1);
            }
            System.out.println("done");
        });

        aToB.start();
        bToA.start();
        start.countDown();
        System.out.println("Total balance: " + totalBalance(a,b));
        aToB.join();
        bToA.join();


    }

    static void transfer(Account from, Account to, long amount){

        Account first = from.id() < to.id() ? from : to;
        Account second = from.id() < to.id() ? to : from;

        synchronized (first) {
            synchronized (second) {
                from.debit(amount);
                to.credit(amount);
            }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    static long totalBalance(Account a, Account b) {
        Account first = a.id() < b.id() ? a : b;
        Account second = a.id() < b.id() ? b : a;

        synchronized (first) {
            synchronized (second) {
                return a.balance() + b.balance();
            }
        }
    }
}
