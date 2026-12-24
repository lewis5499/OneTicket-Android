package com.helmd.oneticket.core;

import java.util.concurrent.atomic.AtomicBoolean;

/** Cancellation + status bridge shared by every engine. */
public final class TaskControl implements TaskContext {
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final TaskListener listener;
    private final String taskId;
    private final String platform;
    private final String mode;
    private final String title;
    private final int maxAttempts;
    private volatile Thread workerThread;
    private volatile boolean finished = false;

    public TaskControl(TaskListener listener, String taskId, String platform, String mode, String title, int maxAttempts) {
        this.listener = listener;
        this.taskId = taskId;
        this.platform = platform;
        this.mode = mode;
        this.title = title;
        this.maxAttempts = maxAttempts;
    }

    public void attach(Thread thread) { this.workerThread = thread; }

    public void cancel() {
        cancelled.set(true);
        Thread t = workerThread;
        if (t != null) t.interrupt();
    }

    public boolean isFinished() { return finished; }

    @Override public boolean isCancelled() { return cancelled.get(); }

    @Override public void log(String level, String message) {
        if (cancelled.get()) return;
        listener.onLog(level, message);
    }

    @Override public synchronized void progress(String status, String message, int attempt, String orderUrl) {
        if (finished) return;
        TaskSnapshot s = new TaskSnapshot();
        s.taskId = taskId;
        s.platform = platform;
        s.mode = mode;
        s.title = title;
        s.status = status;
        s.message = message == null ? "" : message;
        s.attempt = attempt;
        s.maxAttempts = maxAttempts;
        s.orderUrl = orderUrl == null ? "" : orderUrl;
        s.updatedAt = System.currentTimeMillis();
        listener.onSnapshot(s);
    }

    @Override public void sleep(long ms) throws InterruptedException {
        if (ms <= 0) return;
        long end = ClockSync.elapsedMs() + ms;
        while (!cancelled.get()) {
            long remaining = end - ClockSync.elapsedMs();
            if (remaining <= 0) return;
            Thread.sleep(Math.min(100L, remaining));
        }
        throw new InterruptedException("cancelled");
    }

    @Override public synchronized void finish(Outcome outcome) {
        if (finished) return;
        finished = true;
        TaskSnapshot s = new TaskSnapshot();
        s.taskId = taskId;
        s.platform = platform;
        s.mode = mode;
        s.title = title;
        s.status = outcome.status;
        s.message = outcome.message == null ? "" : outcome.message;
        s.orderUrl = outcome.orderUrl == null ? "" : outcome.orderUrl;
        s.updatedAt = System.currentTimeMillis();
        s.maxAttempts = maxAttempts;
        listener.onSnapshot(s);
    }
}
