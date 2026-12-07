package io.aetheris.orchestrator.task;

/** The caller can see the resource but may not change it (HTTP 403). */
public class ForbiddenOperationException extends RuntimeException {
    public ForbiddenOperationException(String message) {
        super(message);
    }
}
