package com.helmd.oneticket.core;

public interface TaskContext {
    boolean isCancelled();
    void log(String level, String message);
    void progress(String status, String message, int attempt, String orderUrl);
    void sleep(long ms) throws InterruptedException;
    void finish(Outcome outcome);
}
