package org.learning;

public class RaceDemo {
    static int count = 0;
    static synchronized void increment(){
        count++;
    }
    public static void main(String[] args) throws InterruptedException {

        Runnable task = () -> {
            for (int i = 0; i < 1_000_000; i++) {
//                count++;
                RaceDemo.increment();
//                synchronized (new Object()) { count++; }
            }
        };
        Thread a = new Thread(task);
        Thread b = new Thread(task);
        a.start();
        b.start();
        a.join();
        b.join();
        System.out.println(count);
    }
}
