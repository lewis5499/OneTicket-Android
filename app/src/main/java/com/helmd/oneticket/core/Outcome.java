package com.helmd.oneticket.core;

public final class Outcome {
    public static final String READY = "READY";
    public static final String WAITING = "WAITING";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String FOUND = "FOUND";
    public static final String COMPLETED = "COMPLETED";
    public static final String ACTION_REQUIRED = "ACTION_REQUIRED";
    public static final String STOPPED = "STOPPED";
    public static final String FAILED = "FAILED";

    public final String status;
    public final String message;
    public final String orderUrl;

    public Outcome(String status, String message, String orderUrl) {
        this.status = status;
        this.message = message;
        this.orderUrl = orderUrl;
    }

    public static Outcome action(String message, String url) {
        return new Outcome(ACTION_REQUIRED, message, url);
    }

    public static Outcome failed(String message, String url) {
        return new Outcome(FAILED, message, url);
    }

    public static Outcome stopped(String message, String url) {
        return new Outcome(STOPPED, message, url);
    }
}
