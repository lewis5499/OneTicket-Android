package com.helmd.oneticket.core;

/** Classified failure so the UI can decide between retry, terminal stop and human hand-off. */
public class TicketException extends Exception {
    public enum Kind { AUTH, RISK, TRANSIENT, TERMINAL, UNKNOWN, VALIDATION, HTTP }

    public final Kind kind;

    public TicketException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public TicketException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }
}
