package com.prdeploy;

public class DomainException extends RuntimeException {

    public enum Reason {
        UNAUTHORIZED,
        FORBIDDEN,
        NOT_FOUND,
        CONFLICT
    }

    private final Reason reason;

    private DomainException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    public static DomainException unauthorized(String message) {
        return new DomainException(Reason.UNAUTHORIZED, message);
    }

    public static DomainException forbidden(String message) {
        return new DomainException(Reason.FORBIDDEN, message);
    }

    public static DomainException notFound(String message) {
        return new DomainException(Reason.NOT_FOUND, message);
    }

    public static DomainException conflict(String message) {
        return new DomainException(Reason.CONFLICT, message);
    }
}
